package org.noep.sa2.vault.workflow;

import java.util.List;

/** One page of a filtered list. */
public record PageView<T>(List<T> items, long total, int page, int size) {
    public static <T> PageView<T> of(List<T> all, int page, int size) {
        int s = Math.max(1, Math.min(size <= 0 ? 20 : size, 200));
        int p = Math.max(0, page);
        int from = Math.min(p * s, all.size());
        return new PageView<>(all.subList(from, Math.min(from + s, all.size())), all.size(), p, s);
    }
}
