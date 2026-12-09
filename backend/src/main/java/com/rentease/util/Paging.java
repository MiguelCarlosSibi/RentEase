package com.rentease.util;

import com.rentease.exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Page/size support for list endpoints. The body stays a plain JSON array, so the React pages keep
 * working; the total number of records is sent in the X-Total-Count header.
 */
public final class Paging {

    public static final int DEFAULT_SIZE = 100;
    public static final int MAX_SIZE = 200;

    private Paging() {
    }

    public static <T> ResponseEntity<List<T>> page(List<T> all, int page, int size) {
        if (page < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Page must be 0 or more",
                    Map.of("page", "Page must be 0 or more"));
        }
        if (size < 1 || size > MAX_SIZE) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Size must be between 1 and " + MAX_SIZE,
                    Map.of("size", "Size must be between 1 and " + MAX_SIZE));
        }
        int from = (int) Math.min((long) page * size, all.size());
        int to = Math.min(from + size, all.size());
        return ResponseEntity.ok()
                .header("X-Total-Count", String.valueOf(all.size()))
                .body(new ArrayList<>(all.subList(from, to)));
    }
}
