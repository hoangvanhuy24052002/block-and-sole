package com.blockandsole.catalog;

import com.blockandsole.shared.storage.StorageService;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Removes the files of deleted product images once the grace period has passed (spec section 7: "deleting hides
 * an image at once; a job later removes the file if nothing uses it"). Orders copy product details as text and
 * campaigns use their own media files, so a deleted product image is used by nothing once its row is hidden.
 * The row is kept (with {@code file_removed_at}) as history. Off in automated tests; tests call {@link #run()}.
 */
@Component
public class ImageCleanupJob {

    private static final Logger log = LoggerFactory.getLogger(ImageCleanupJob.class);
    private static final int BATCH = 100;

    private final JdbcClient jdbc;
    private final StorageService storage;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final Duration grace;
    private final boolean jobsEnabled;

    public ImageCleanupJob(JdbcClient jdbc, StorageService storage, TransactionTemplate tx, Clock clock,
                           @Value("${app.storage.deleted-image-grace:PT24H}") Duration grace,
                           @Value("${app.jobs.enabled:true}") boolean jobsEnabled) {
        this.jdbc = jdbc;
        this.storage = storage;
        this.tx = tx;
        this.clock = clock;
        this.grace = grace;
        this.jobsEnabled = jobsEnabled;
    }

    @Scheduled(fixedDelayString = "PT1H", initialDelayString = "PT5M")
    void scheduled() {
        if (jobsEnabled) {
            run();
        }
    }

    /** Removes up to one batch of files; returns how many. */
    public int run() {
        Timestamp cutoff = Timestamp.from(clock.instant().minus(grace));
        List<Long> due = jdbc.sql("""
                        SELECT id FROM product_image
                        WHERE deleted_at IS NOT NULL AND deleted_at < :cutoff AND file_removed_at IS NULL
                        ORDER BY deleted_at LIMIT :batch
                        """)
                .param("cutoff", cutoff).param("batch", BATCH).query(Long.class).list();
        int removed = 0;
        for (long id : due) {
            Boolean done = tx.execute(status -> {
                // Lock the row: an upload of the same file reuses the key and must wait for this to finish.
                var key = jdbc.sql("""
                                SELECT storage_key FROM product_image
                                WHERE id = :id AND deleted_at IS NOT NULL AND file_removed_at IS NULL FOR UPDATE SKIP LOCKED
                                """)
                        .param("id", id).query(String.class).optional();
                if (key.isEmpty()) {
                    return false;
                }
                boolean stillUsed = jdbc.sql("""
                                SELECT EXISTS (SELECT 1 FROM product_image WHERE storage_key = :key AND id <> :id AND file_removed_at IS NULL)
                                """)
                        .param("key", key.get()).param("id", id).query(Boolean.class).single();
                if (!stillUsed) {
                    storage.delete(key.get());
                }
                jdbc.sql("UPDATE product_image SET file_removed_at = :now WHERE id = :id")
                        .param("now", Timestamp.from(clock.instant())).param("id", id).update();
                return true;
            });
            if (Boolean.TRUE.equals(done)) {
                removed++;
            }
        }
        if (removed > 0) {
            log.info("Removed {} deleted product image file(s)", removed);
        }
        return removed;
    }
}
