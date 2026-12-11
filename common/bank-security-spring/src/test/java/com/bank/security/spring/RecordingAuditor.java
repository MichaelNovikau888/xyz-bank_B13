package com.bank.security.spring;

import com.bank.security.BankPrincipal;
import com.bank.security.StaffAccessAuditor;
import com.bank.security.StaffAccessEvent;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/** Тестовый {@link StaffAccessAuditor}: запоминает события (заменяет логирующий по умолчанию). */
class RecordingAuditor implements StaffAccessAuditor {

    private final List<StaffAccessEvent> events = new CopyOnWriteArrayList<>();

    @Override
    public void record(BankPrincipal actor, String action, String resource, Long targetProfileId) {
        events.add(StaffAccessEvent.of(actor, action, resource, targetProfileId, Instant.now()));
    }

    List<StaffAccessEvent> events() {
        return List.copyOf(events);
    }

    void clear() {
        events.clear();
    }
}

