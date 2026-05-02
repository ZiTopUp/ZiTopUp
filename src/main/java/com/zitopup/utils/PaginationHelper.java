package com.zitopup.utils;

import java.util.Collections;
import java.util.List;

/**
 * Generic pagination helper for list outputs in commands.
 */
public final class PaginationHelper {

    private PaginationHelper() {}

    public static int totalPages(int totalItems, int pageSize) {
        if (pageSize <= 0) return 1;
        return Math.max(1, (int) Math.ceil((double) Math.max(0, totalItems) / pageSize));
    }

    public static int clampPage(int requestedPage, int totalPages) {
        return Math.max(1, Math.min(requestedPage, Math.max(1, totalPages)));
    }

    public static <T> List<T> pageSlice(List<T> input, int page, int pageSize) {
        if (input == null || input.isEmpty()) return Collections.emptyList();
        int pages = totalPages(input.size(), pageSize);
        int current = clampPage(page, pages);
        int from = (current - 1) * pageSize;
        int to = Math.min(from + pageSize, input.size());
        return input.subList(from, to);
    }
}
