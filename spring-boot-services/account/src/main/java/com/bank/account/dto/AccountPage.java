package com.bank.account.dto;

import java.util.List;

/**
 * Страница счетов (SPEC §4.3, Q1): {@code content, total, page, size}.
 * Формат отличается от {@code PagedResponse} в payment-api (там {@code totalElements, totalPages, ...}) —
 * расхождение записано находкой в SPEC §9 до решения владельца.
 *
 * @param content счета страницы
 * @param total   общее число счетов
 * @param page    номер страницы (с нуля)
 * @param size    запрошенный размер страницы
 */
public record AccountPage(List<AccountDto> content, long total, int page, int size) {
}

