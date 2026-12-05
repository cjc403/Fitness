package com.gym.fitness;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.datasource.init.ScriptUtils;

import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Executes the actual historical backfill and corrective SQL on a minimal database.
 * H2 cannot create PostgreSQL partial indexes, so only that V28 DDL is adapted to
 * an ordinary nullable unique index. PostgreSQL migration verification is separate.
 */
class CampaignAttributionMigrationTest {
    private static final String V28 = "db/migration/V28__campaign_audience_and_persona_freshness.sql";
    private static final String V29 = "db/migration/V29__quarantine_unproven_campaign_coupon_links.sql";
    private Connection db;

    @BeforeEach
    void createMinimalPreV28Schema() throws Exception {
        db = DriverManager.getConnection("jdbc:h2:mem:campaign_migration_" + UUID.randomUUID()
                + ";MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE");
        sql("CREATE TABLE campaign (id BIGINT PRIMARY KEY, coupon_template_id BIGINT)");
        sql("CREATE TABLE member_coupon (id BIGINT PRIMARY KEY, member_id BIGINT, "
                + "coupon_template_id BIGINT, created_at TIMESTAMP)");
        sql("CREATE TABLE campaign_issue (id BIGINT PRIMARY KEY, campaign_id BIGINT, "
                + "member_id BIGINT, issued_at TIMESTAMP)");
        sql("INSERT INTO campaign VALUES (10, 100), (11, 200), (12, 300)");
        // A normal-channel coupon issued years before the activity is nevertheless unique.
        sql("INSERT INTO member_coupon VALUES (101, 1, 100, TIMESTAMP '2020-01-01 09:00:00')");
        // Equal timestamps are not independent proof of source either.
        sql("INSERT INTO member_coupon VALUES (201, 2, 200, TIMESTAMP '2026-10-20 10:00:00')");
        sql("INSERT INTO member_coupon VALUES (301, 3, 300, TIMESTAMP '2026-10-20 10:00:00'),"
                + "(302, 3, 300, TIMESTAMP '2026-10-20 10:00:01')");
        sql("INSERT INTO campaign_issue VALUES (1, 10, 1, TIMESTAMP '2026-10-20 10:00:00'),"
                + "(2, 11, 2, TIMESTAMP '2026-10-20 10:00:00'),"
                + "(3, 12, 3, TIMESTAMP '2026-10-20 10:00:00')");
        sql("ALTER TABLE campaign_issue ADD COLUMN member_coupon_id BIGINT");
        var historicalSql = new ClassPathResource(V28).getContentAsString(StandardCharsets.UTF_8);
        var backfill = Pattern.compile("(?s)UPDATE campaign_issue ci.*?;").matcher(historicalSql);
        if (!backfill.find()) throw new IllegalStateException("Historical V28 backfill is missing");
        sql(backfill.group());
        sql("CREATE UNIQUE INDEX uq_campaign_issue_member_coupon ON campaign_issue (member_coupon_id)");
    }

    @AfterEach
    void closeDatabase() throws Exception {
        if (db != null) db.close();
    }

    @Test
    void removesOrdinaryCouponGuessedByV28FromExactAttribution() throws Exception {
        assertThat(value(1, "member_coupon_id")).as("V28 actually reproduces the erroneous guess")
                .isEqualTo(101L);
        applyRepair();
        assertThat(value(1, "member_coupon_id")).as("an unproven ordinary coupon must not count as campaign-issued")
                .isNull();
    }

    @Test
    void keepsEveryOldCandidateForAuditIncludingPlausibleButUnprovenLinks() throws Exception {
        // An old writer could also store an exact ID after V28; no persisted provenance
        // distinguishes that row from a V28 guess, so the repair must be conservative.
        sql("INSERT INTO member_coupon VALUES (401, 4, 100, TIMESTAMP '2026-10-21 10:00:00')");
        sql("INSERT INTO campaign_issue VALUES (4, 10, 4, TIMESTAMP '2026-10-21 10:00:00', 401)");
        applyRepair();
        assertThat(value(1, "legacy_member_coupon_id")).isEqualTo(101L);
        assertThat(value(2, "legacy_member_coupon_id")).isEqualTo(201L);
        assertThat(value(4, "legacy_member_coupon_id")).isEqualTo(401L);
        assertThat(value(2, "member_coupon_id")).isNull();
        assertThat(value(4, "member_coupon_id")).isNull();
        assertThat(value(1, "campaign_id")).isEqualTo(10L);
        assertThat(value(1, "member_id")).isEqualTo(1L);
    }

    @Test
    void leavesAmbiguousNullAttributionAndUnderlyingCouponsUntouched() throws Exception {
        assertThat(value(3, "member_coupon_id")).isNull();
        applyRepair();
        assertThat(value(3, "member_coupon_id")).isNull();
        assertThat(value(3, "legacy_member_coupon_id")).isNull();
        try (var statement = db.createStatement(); var rows = statement.executeQuery("SELECT COUNT(*) FROM member_coupon")) {
            assertThat(rows.next()).isTrue();
            assertThat(rows.getInt(1)).isEqualTo(4);
        }
    }

    @Test
    void preservesNewExactIdsAndTheirUniquenessAfterUpgrade() throws Exception {
        applyRepair();
        sql("INSERT INTO member_coupon VALUES (501, 5, 100, TIMESTAMP '2026-10-23 20:00:00')");
        sql("INSERT INTO campaign_issue VALUES (5, 10, 5, TIMESTAMP '2026-10-23 20:00:00', 501, NULL)");
        assertThat(value(5, "member_coupon_id")).isEqualTo(501L);
        assertThat(value(5, "legacy_member_coupon_id")).isNull();
        assertThatThrownBy(() -> sql("INSERT INTO campaign_issue VALUES "
                + "(6, 11, 5, TIMESTAMP '2026-10-23 20:00:01', 501, NULL)"))
                .isInstanceOf(SQLException.class)
                .satisfies(error -> assertThat(((SQLException) error).getSQLState()).isEqualTo("23505"));
        assertThat(value(5, "member_coupon_id")).isEqualTo(501L);
    }

    private void applyRepair() throws Exception {
        var migration = new ClassPathResource(V29);
        // A missing corrective migration deliberately leaves the original faulty state,
        // making the regression fail on data behavior, including the initial red run.
        if (migration.exists()) ScriptUtils.executeSqlScript(db, migration);
    }

    private Long value(long id, String column) throws Exception {
        try (var statement = db.createStatement();
             ResultSet rows = statement.executeQuery("SELECT " + column + " FROM campaign_issue WHERE id = " + id)) {
            assertThat(rows.next()).isTrue();
            return rows.getObject(1, Long.class);
        }
    }

    private void sql(String sql) throws SQLException {
        try (var statement = db.createStatement()) { statement.execute(sql); }
    }
}
