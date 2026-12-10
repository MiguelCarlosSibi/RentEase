package com.rentease.util;

import com.rentease.exception.ApiException;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;

/** Small helper so list endpoints return one page at a time instead of every row. */
public final class Paging {

    public static final int DEFAULT_SIZE = 100;
    public static final int MAX_SIZE = 200;

    private Paging() {
    }

    public static <T> List<T> slice(List<T> all, int page, int size) {
        if (page < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid paging parameters.",
                    Map.of("page", "Page number cannot be negative."));
        }
        if (size < 1) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid paging parameters.",
                    Map.of("size", "Page size must be at least 1."));
        }
        int safeSize = Math.min(size, MAX_SIZE);
        long from = (long) page * safeSize;
        if (from >= all.size()) {
            return List.of();
        }
        int to = (int) Math.min(from + safeSize, all.size());
        return all.subList((int) from, to);
    }
}