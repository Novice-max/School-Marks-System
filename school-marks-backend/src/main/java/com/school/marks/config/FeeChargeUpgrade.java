package com.school.marks.config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One-time, repeat-safe upgrade of fee_charges for extras, run at every start (does nothing once done):
 *  - the label column and the unique rule (learner, year, term, item, label), so a learner can have several extras;
 *  - the item check allows EXTRA;
 *  - old Saturday classes / Project-trip / Other lines become extras with that name.
 * Amounts are never touched, so every total and balance stays exactly the same.
 */
@Slf4j
@Component
@Order(1)
public class FeeChargeUpgrade implements ApplicationRunner {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public FeeChargeUpgrade(JdbcTemplate jdbc, TransactionTemplate tx) { this.jdbc = jdbc; this.tx = tx; }

    @Override
    public void run(ApplicationArguments args) {
        if (jdbc.queryForObject("SELECT to_regclass('fee_charges') IS NOT NULL", Boolean.class) != Boolean.TRUE) return;
        tx.executeWithoutResult(st -> {
            Long before = jdbc.queryForObject("SELECT COALESCE(sum(amount), 0) FROM fee_charges", Long.class);
            jdbc.execute("ALTER TABLE fee_charges ADD COLUMN IF NOT EXISTS label varchar(60) NOT NULL DEFAULT ''");
            jdbc.execute("ALTER TABLE fee_charges DROP CONSTRAINT IF EXISTS fee_charges_item_check");
            jdbc.execute("""
                    ALTER TABLE fee_charges ADD CONSTRAINT fee_charges_item_check CHECK (item IN
                    ('REGISTRATION','TUITION','TRANSPORT','LUNCH','SATURDAY_CLASSES','PROJECT_TRIP','UNIFORM','OTHER','EXTRA'))""");
            jdbc.execute("ALTER TABLE fee_charges DROP CONSTRAINT IF EXISTS uq_fee_charge");
            Boolean has = jdbc.queryForObject("SELECT EXISTS (SELECT 1 FROM pg_constraint WHERE conname = 'uq_fee_charge_label')", Boolean.class);
            if (!Boolean.TRUE.equals(has))
                jdbc.execute("ALTER TABLE fee_charges ADD CONSTRAINT uq_fee_charge_label UNIQUE (student_id, academic_year, term, item, label)");
            int sat = jdbc.update("UPDATE fee_charges SET item = 'EXTRA', label = 'Saturday classes' WHERE item = 'SATURDAY_CLASSES'");
            int trip = jdbc.update("UPDATE fee_charges SET item = 'EXTRA', label = 'Project / trip' WHERE item = 'PROJECT_TRIP'");
            int other = jdbc.update("UPDATE fee_charges SET item = 'EXTRA', label = CASE WHEN label = '' THEN 'Other' ELSE label END WHERE item = 'OTHER'");
            Long after = jdbc.queryForObject("SELECT COALESCE(sum(amount), 0) FROM fee_charges", Long.class);
            if (!before.equals(after)) throw new IllegalStateException("Fee upgrade would change the charged total; nothing was changed");
            if (sat + trip + other > 0)
                log.info("Fee extras: {} Saturday classes, {} project/trip and {} other lines are now extras (total charged unchanged: {})",
                        sat, trip, other, after);
        });
    }
}
