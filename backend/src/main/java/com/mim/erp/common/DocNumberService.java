package com.mim.erp.common;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.Year;

/**
 * Generates human-readable document numbers like SR-2026-000123, GRN-00012 or SI#000025.
 * Backed by a Postgres sequence per prefix, created lazily.
 */
@Service
public class DocNumberService {

    private final JdbcTemplate jdbc;

    public DocNumberService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public synchronized String next(String prefix) {
        return "%s-%d-%06d".formatted(prefix, Year.now().getValue(), nextValue(prefix));
    }

    /** Short number without the year, like GRN-00012 (digits = 5). The sequence never restarts, so it stays unique over the years. */
    public synchronized String nextShort(String prefix, int digits) {
        return prefix + "-" + ("%0" + digits + "d").formatted(nextValue(prefix));
    }

    /**
     * Number like SI#000025. {@code counter} names the sequence, which can differ from the printed prefix: purchase
     * orders and direct purchases share one (both PI#), and challans (CN#) must not share one with credit notes (CN-).
     */
    public synchronized String nextHash(String prefix, String counter) {
        return "%s#%06d".formatted(prefix, nextValue(counter));
    }

    /** Gapless number like RV#000004, counted like {@link #nextGapless}. */
    public String nextGaplessHash(String prefix) {
        return nextGapless(prefix).replace('-', '#');
    }

    /**
     * Next gapless number without the year, like JE-000076. One counter for all years (doc_counter, yr = 0);
     * its row stays locked until the posting transaction ends, so a rolled-back posting leaves no gap.
     */
    public String nextGapless(String prefix) {
        Long n = jdbc.queryForObject(
            "insert into doc_counter (prefix, yr, last_no) values (?, 0, 1) "
          + "on conflict (prefix, yr) do update set last_no = doc_counter.last_no + 1 returning last_no",
            Long.class, prefix);
        return "%s-%06d".formatted(prefix, n);
    }

    private long nextValue(String prefix) {
        String seq = "seq_" + prefix.toLowerCase();
        jdbc.execute("CREATE SEQUENCE IF NOT EXISTS " + seq);
        return jdbc.queryForObject("SELECT nextval('" + seq + "')", Long.class);
    }
}
