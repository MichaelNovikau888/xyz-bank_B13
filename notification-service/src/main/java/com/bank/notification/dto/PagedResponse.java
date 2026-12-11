package com.bank.notification.dto;

import org.eclipse.microprofile.openapi.annotations.media.Schema;

import java.util.List;

/**
 * Постраничный ответ. Используется в GET /api/v1/notifications/{clientId}.
 */
@Schema(description = "Постраничный ответ")
public class PagedResponse<T> {

    @Schema(description = "Список элементов текущей страницы")
    public List<T> content;

    @Schema(description = "Общее количество записей", example = "87")
    public long total;

    @Schema(description = "Текущий номер страницы (0-based)", example = "0")
    public int page;

    @Schema(description = "Размер страницы", example = "20")
    public int size;

    @Schema(description = "Общее количество страниц", example = "5")
    public int totalPages;

    public PagedResponse(List<T> content, long total, int page, int size) {
        this.content    = content;
        this.total      = total;
        this.page       = page;
        this.size       = size;
        this.totalPages = size > 0 ? (int) Math.ceil((double) total / size) : 0;
    }
}


