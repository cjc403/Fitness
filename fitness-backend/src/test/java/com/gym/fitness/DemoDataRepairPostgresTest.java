package com.gym.fitness;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gym.fitness.config.DemoDataRepairRunner;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.*;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.*;
import static org.assertj.core.api.Assertions.assertThat;

/** Non-destructive schema validation; writes only to the explicitly marked disposable clone. */
@EnabledIfEnvironmentVariable(named="FITCHAIN_DEMO_REPAIR_TEST_DB_URL",matches=".+")
@SpringBootTest(properties={"spring.jpa.hibernate.ddl-auto=validate","spring.flyway.enabled=true",
        "app.ai.enabled=false","fitness.operations.enabled=false","fitness.demo.repair=false",
        "app.startup-validation.enabled=false","management.server.port=0"})
@ActiveProfiles({"prod","demo"})
class DemoDataRepairPostgresTest {
    @DynamicPropertySource static void database(DynamicPropertyRegistry p) {
        String url=System.getenv("FITCHAIN_DEMO_REPAIR_TEST_DB_URL");
        if(!"jdbc:postgresql://127.0.0.1:55470/residual_clone".equals(url))throw new IllegalArgumentException("Dedicated residual_clone only");
        p.add("spring.datasource.url",()->url);p.add("spring.datasource.username",()->"fitness_user");
        p.add("spring.datasource.password",()->System.getenv("FITCHAIN_TEST_DB_PASSWORD"));
        p.add("jwt.secret",()->"Synthetic-demo-repair-test-secret-with-at-least-sixty-four-characters-2026");
    }
    @Autowired JdbcTemplate jdbc;
    @Autowired DemoDataRepairRunner repair;
    @Autowired ObjectMapper json;
    Long venue;
    @BeforeEach void isolate() {
        assertThat(jdbc.queryForObject("select current_database()",String.class)).isEqualTo("residual_clone");
        assertThat(jdbc.queryForObject("select inet_server_port()",Integer.class)).isEqualTo(55470);
        assertThat(jdbc.queryForObject("select id from residual_isolation_marker",String.class)).isEqualTo("residual-repair-20261023-191600");
        venue=jdbc.queryForObject("select id from venue where code='DEMO-VENUE'",Long.class);
    }
    void runRepair() {
        ReflectionTestUtils.setField(repair,"enabled",true);
        try {repair.run(new DefaultApplicationArguments());}
        finally {ReflectionTestUtils.setField(repair,"enabled",false);}
    }
    String outsideBodyDigest() {
        return jdbc.queryForObject("select md5(coalesce(string_agg(row_to_json(b)::text,'' order by b.id),'')) from body_measurement b join venue v on v.id=b.venue_id where v.code<>'DEMO-VENUE'",String.class);
    }
    @Test void historicalInvalidMeasurementsAreQuarantinedWithTheirOriginalValues() throws Exception {
        jdbc.update("insert into body_measurement(member_id,venue_id,measured_on,weight_kg,note) select min(id),?,date '1900-01-01',72.50,'Synthetic invalid chronology fixture' from member where venue_id=?",venue,venue);
        var originals=jdbc.queryForList("select b.id,row_to_json(b)::text as snapshot from body_measurement b join member m on m.id=b.member_id where b.venue_id=? and m.venue_id=? and b.measured_on<m.created_at::date",venue,venue);
        assertThat(originals).isNotEmpty();String protectedDigest=outsideBodyDigest();
        runRepair();
        assertThat(jdbc.queryForObject("select count(*) from body_measurement b join member m on m.id=b.member_id where b.venue_id=? and b.measured_on<m.created_at::date",Long.class,venue)).isZero();
        assertThat(outsideBodyDigest()).isEqualTo(protectedDigest);
        for(var original:originals){
            String snapshot=jdbc.queryForObject("select original_json from demo_measurement_quarantine where original_measurement_id=?",String.class,original.get("id"));
            assertThat(json.readTree(snapshot)).isEqualTo(json.readTree(original.get("snapshot").toString()));
        }
    }
    @Test void existingBareDemoAccountsGainBalancedFundingAndValueEvents() {
        runRepair();
        assertThat(jdbc.queryForObject("select count(*) from entitlement_value_account a where a.venue_id=? and a.verification_status='VERIFIED' and a.balance_cents<>(select coalesce(sum(f.remaining_cents),0) from entitlement_funding f where f.entitlement_id=a.entitlement_id)",Long.class,venue)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from entitlement_value_account a where a.venue_id=? and a.verification_status='VERIFIED' and a.balance_cents<>(select coalesce(sum(e.delta_cents),0) from entitlement_value_event e where e.entitlement_id=a.entitlement_id)",Long.class,venue)).isZero();
        assertThat(jdbc.queryForObject("select count(*) from member_entitlement e join entitlement_value_account a on a.entitlement_id=e.id where e.venue_id=? and e.remaining_uses is null and a.balance_cents>0 and not exists(select 1 from entitlement_term_period p where p.entitlement_id=e.id)",Long.class,venue)).isZero();
    }
    @Test void repairIsIdempotentAndDoesNotRewriteExistingLedgerRows() {
        runRepair();
        String before=ledgerDigest();runRepair();assertThat(ledgerDigest()).isEqualTo(before);
    }
    String ledgerDigest() {
        return jdbc.queryForObject("select md5((select coalesce(string_agg(row_to_json(f)::text,'' order by f.id),'') from entitlement_funding f)||(select coalesce(string_agg(row_to_json(e)::text,'' order by e.id),'') from entitlement_value_event e))",String.class);
    }
}
