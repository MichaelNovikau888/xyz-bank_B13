package com.bank.security.quarkus;

import com.bank.security.BankPrincipal;
import com.bank.security.StaffAccessAuditor;

import java.util.ArrayList;
import java.util.List;

/** Запоминает вызовы аудита; по желанию бросает исключение (проверка fail-closed). */
class RecordingAuditor implements StaffAccessAuditor {

    record Call(BankPrincipal actor, String action, String resource, Long targetProfileId) {
    }

    final List<Call> calls = new ArrayList<>();
    RuntimeException failure;

    @Override
    public void record(BankPrincipal actor, String action, String resource, Long targetProfileId) {
        if (failure != null) {
            throw failure;
        }
        calls.add(new Call(actor, action, resource, targetProfileId));
    }
}

