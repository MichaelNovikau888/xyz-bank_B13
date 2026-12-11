package com.bank.account.service;

import com.bank.account.dto.CreateCreditCardRequest;
import com.bank.account.dto.CreditCardDto;
import com.bank.account.dto.UpdateCardLimitRequest;
import com.bank.account.entity.Account;
import com.bank.account.entity.CreditCard;
import com.bank.account.enums.CardStatus;
import com.bank.account.exception.custom_exceptions.ValidationException;
import com.bank.account.mapper.CreditCardMapper;
import com.bank.account.producers.CardEventProducer;
import com.bank.account.repository.AccountRepository;
import com.bank.account.repository.CreditCardRepository;
import com.bank.account.security.CardAccessGuard;
import com.bank.account.security.CardAccessGuard.CardAccess;
import com.bank.account.utils.CardNumberGenerator;
import com.bank.account.utils.CvvHasher;
import com.bank.security.BankPrincipal;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.stream.Collectors;

/*
 // Implementation of {@link CreditCardService}.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class CreditCardServiceImpl implements CreditCardService {

    private final CreditCardRepository creditCardRepository;
    private final AccountRepository accountRepository;
    private final CreditCardMapper creditCardMapper;
    private final CardNumberGenerator cardNumberGenerator;
    private final CvvHasher cvvHasher;
    private final CardEventProducer cardEventProducer;
    private final CardAccessGuard cardAccessGuard;

    /** Maximum number of active cards per account. */
    private static final int MAX_CARDS_PER_ACCOUNT = 5;

    @Override
    @Transactional
    public CreditCardDto create(BankPrincipal principal, CreateCreditCardRequest request) {
        log.info("Creating credit card for account: {}", request.getAccountId());

        // Владение счётом: USER — только свой (иначе 403), ADMIN — любой (нет счёта — 404)
        Account account = cardAccessGuard.accountForOwnerOr(
                principal, request.getAccountId(), CardAccessGuard.ADMIN_ONLY);

        // Check maximum cards limit
        long activeCardsCount = creditCardRepository
                .countByAccountIdAndStatus(request.getAccountId(), CardStatus.ACTIVE);
        if (activeCardsCount >= MAX_CARDS_PER_ACCOUNT) {
            throw new ValidationException(
                    "Maximum number of cards (" + MAX_CARDS_PER_ACCOUNT + ") reached for this account");
        }

        // Build card entity from request
        CreditCard card = creditCardMapper.toEntity(request);

        // Generate unique Luhn-valid card number
        String cardNumber;
        do {
            cardNumber = cardNumberGenerator.generate(request.getCardType());
        } while (creditCardRepository.existsByCardNumber(cardNumber));
        card.setCardNumber(cardNumber);

        // Hash CVV — never store plain text!
        card.setCvvHash(cvvHasher.hash(request.getCvv()));

        CreditCard saved = creditCardRepository.save(card);

        // Publish Kafka event (clientId события = profileId владельца счёта)
        cardEventProducer.sendCardCreated(saved, account.getProfileId());

        CreditCardDto dto = creditCardMapper.toDto(saved);
        log.info("Credit card created. ID: {}, Masked: {}", saved.getId(), dto.getMaskedCardNumber());
        return dto;
    }

    @Override
    @Transactional(readOnly = true)
    public Owned<CreditCardDto> getById(BankPrincipal principal, Long id) {
        log.debug("Fetching credit card by ID: {}", id);
        CardAccess access = cardAccessGuard.cardForOwnerOr(principal, id, CardAccessGuard.STAFF);
        return new Owned<>(creditCardMapper.toDto(access.card()), access.ownerProfileId());
    }

    @Override
    @Transactional(readOnly = true)
    public Owned<List<CreditCardDto>> getByAccountId(BankPrincipal principal, Long accountId) {
        log.debug("Fetching credit cards for account: {}", accountId);
        Account account = cardAccessGuard.accountForOwnerOr(principal, accountId, CardAccessGuard.STAFF);
        List<CreditCardDto> cards = creditCardRepository.findByAccountId(accountId)
                .stream()
                .map(creditCardMapper::toDto)
                .collect(Collectors.toList());
        return new Owned<>(cards, account.getProfileId());
    }

    @Override
    @Transactional(readOnly = true)
    public List<CreditCardDto> getByProfileId(long profileId) {
        log.debug("Fetching credit cards for client: {}", profileId);
        List<Long> accountIds = accountRepository.findAllByProfileId(profileId).stream()
                .map(Account::getId)
                .toList();
        if (accountIds.isEmpty()) {
            return List.of();
        }
        return creditCardRepository.findByAccountIdIn(accountIds).stream()
                .map(creditCardMapper::toDto)
                .collect(Collectors.toList());
    }

    @Override
    @Transactional
    public CreditCardDto block(BankPrincipal principal, Long id) {
        log.info("Blocking credit card: {}", id);
        CardAccess access = cardAccessGuard.cardForOwnerOr(principal, id, CardAccessGuard.STAFF);
        CreditCard card = access.card();

        if (card.getStatus() == CardStatus.BLOCKED) {
            throw new ValidationException("Card is already blocked");
        }

        card.block();
        CreditCard updated = creditCardRepository.save(card);
        cardEventProducer.sendCardBlocked(updated, access.ownerProfileId());

        log.info("Credit card blocked: {}", id);
        return creditCardMapper.toDto(updated);
    }

    @Override
    @Transactional
    public CreditCardDto unblock(BankPrincipal principal, Long id) {
        log.info("Unblocking credit card: {}", id);
        CardAccess access = cardAccessGuard.cardForRoles(principal, id, CardAccessGuard.STAFF);
        CreditCard card = access.card();

        // IllegalStateException из CreditCard.unblock() дал бы 500 (его нельзя маппить в 400: так же
        // выглядит fail-closed аудит) — проверяем заранее и отвечаем доменной ошибкой → 400
        if (card.isExpired()) {
            throw new ValidationException("Cannot unblock expired card");
        }
        card.unblock();
        CreditCard updated = creditCardRepository.save(card);
        cardEventProducer.sendCardUnblocked(updated, access.ownerProfileId());

        log.info("Credit card unblocked: {}", id);
        return creditCardMapper.toDto(updated);
    }

    @Override
    @Transactional
    public CreditCardDto updateLimit(BankPrincipal principal, Long id, UpdateCardLimitRequest request) {
        log.info("Updating limits for credit card: {}", id);
        CardAccess access = cardAccessGuard.cardForOwnerOr(principal, id, CardAccessGuard.ADMIN_ONLY);
        CreditCard card = access.card();

        if (request.getDailyLimit() != null && request.getMonthlyLimit() != null
                && request.getDailyLimit().compareTo(request.getMonthlyLimit()) > 0) {
            throw new ValidationException("Daily limit cannot exceed monthly limit");
        }

        if (request.getDailyLimit() != null) {
            card.setDailyLimit(request.getDailyLimit());
        }
        if (request.getMonthlyLimit() != null) {
            card.setMonthlyLimit(request.getMonthlyLimit());
        }

        CreditCard updated = creditCardRepository.save(card);
        cardEventProducer.sendCardLimitChanged(updated, access.ownerProfileId());

        log.info("Credit card limits updated: {}", id);
        return creditCardMapper.toDto(updated);
    }

    @Override
    @Transactional
    public void delete(BankPrincipal principal, Long id) {
        log.info("Deleting credit card: {}", id);
        CardAccess access = cardAccessGuard.cardForRoles(principal, id, CardAccessGuard.ADMIN_ONLY);
        creditCardRepository.deleteById(access.card().getId());
        log.info("Credit card deleted: {}", id);
    }
}
