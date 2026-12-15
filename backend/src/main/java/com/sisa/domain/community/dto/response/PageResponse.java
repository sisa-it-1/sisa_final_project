package com.sisa.domain.community.dto.response;

import java.util.List;
import java.util.function.Function;
import org.springframework.data.domain.Page;

/** 一覧の応答。page は 0 から数える。 */
public record PageResponse<T>(
    List<T> items, int page, int size, long totalElements, int totalPages) {

  /** Spring の Page を、画面に渡す形に変える */
  public static <E, T> PageResponse<T> from(Page<E> page, Function<E, T> converter) {
    return new PageResponse<>(
        page.getContent().stream().map(converter).toList(),
        page.getNumber(),
        page.getSize(),
        page.getTotalElements(),
        page.getTotalPages());
  }
}
