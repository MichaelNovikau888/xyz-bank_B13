package com.bank.profile.dto;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import java.util.List;

/**
 * Постраничный ответ для GET /api/profiles.
 */
@Schema(description = "Постраничный список профилей")
public class PagedProfileResponse {

    @Schema(description = "Список профилей на текущей странице")
    public List<ProfileDto> content;

    @Schema(description = "Общее количество активных профилей", example = "42")
    public long total;

    @Schema(description = "Текущий номер страницы (0-based)", example = "0")
    public int page;

    @Schema(description = "Размер страницы", example = "20")
    public int size;

    @Schema(description = "Общее количество страниц", example = "3")
    public int totalPages;

    public PagedProfileResponse(List<ProfileDto> content, long total, int page, int size) {
        this.content    = content;
        this.total      = total;
        this.page       = page;
        this.size       = size;
        this.totalPages = size > 0 ? (int) Math.ceil((double) total / size) : 0;
    }
}


