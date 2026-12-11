package com.bank.authorization.dto;

import java.util.List;

/** Страница списка пользователей в формате SPEC §4.3: {@code {"content","total","page","size"}}. */
public record StaffUserPage(List<StaffUserResponse> content, long total, int page, int size) {
}

