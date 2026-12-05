package com.gym.fitness;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gym.fitness.module.auth.entity.SysUserEntity;
import com.gym.fitness.module.auth.repository.SysUserRepository;
import com.gym.fitness.module.member.entity.MemberEntity;
import com.gym.fitness.module.member.repository.MemberRepository;
import com.gym.fitness.module.organization.entity.VenueEntity;
import com.gym.fitness.module.organization.repository.RoleRepository;
import com.gym.fitness.module.organization.repository.VenueRepository;
import com.gym.fitness.security.JwtTokenProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * F02 回归：真实 PostgreSQL 下库存 1、两个会员并发领券，最多只能发出 1 张。
 *
 * <p>只在显式传入独占隔离库参数时运行：
 * {@code -Dcoupon.test.pgurl=jdbc:postgresql://127.0.0.1:55470/coupon_junit}</p>
 */
@SpringBootTest(properties = {
        "spring.jpa.hibernate.ddl-auto=validate",
        "spring.flyway.enabled=true",
        "app.ai.enabled=false",
        "fitness.operations.enabled=false"})
@AutoConfigureMockMvc
@EnabledIfSystemProperty(named = "coupon.test.pgurl", matches = ".+")
class CouponConcurrencyPostgresTest {

    @DynamicPropertySource
    static void isolatedPostgres(DynamicPropertyRegistry registry) {
        String url = System.getProperty("coupon.test.pgurl");
        if (!"jdbc:postgresql://127.0.0.1:55470/coupon_junit".equals(url)) {
            throw new IllegalArgumentException("Only exact isolated coupon_junit JDBC is allowed");
        }
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", () -> "fitness_user");
        registry.add("spring.datasource.password", () -> "isolated-test");
        registry.add("spring.datasource.driver-class-name", () -> "org.postgresql.Driver");
    }

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JwtTokenProvider jwt;
    @Autowired VenueRepository venues;
    @Autowired RoleRepository roles;
    @Autowired SysUserRepository users;
    @Autowired MemberRepository members;
    @Autowired PlatformTransactionManager transactions;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;

    private <T> T tx(java.util.function.Supplier<T> action) {
        return new TransactionTemplate(transactions).execute(status -> action.get());
    }

    @Test
    void twoConcurrentIssuesCannotExceedTemplateStock() throws Exception {
        VenueEntity venue = tx(() -> venue());
        SysUserEntity manager = tx(() -> account("MANAGER", venue.getId()));
        MemberEntity a = tx(() -> member(venue, "A"));
        MemberEntity b = tx(() -> member(venue, "B"));

        JsonNode template = raw(manager, "/api/v1/commercial/coupons", Map.of(
                "name", "并发券-" + UUID.randomUUID(),
                "couponType", "FULL_REDUCTION",
                "thresholdCents", 10000,
                "discountCents", 2000,
                "totalQuantity", 1,
                "validFrom", LocalDate.now().toString(),
                "validUntil", LocalDate.now().plusDays(30).toString(),
                "status", "ACTIVE"));
        assertThat(template.path("code").asInt()).isZero();
        long templateId = template.path("data").path("id").asLong();

        List<JsonNode> results = race(
                () -> raw(manager, "/api/v1/commercial/coupons/" + templateId + "/issue",
                        Map.of("memberIds", List.of(a.getId()), "quantityPerMember", 1)),
                () -> raw(manager, "/api/v1/commercial/coupons/" + templateId + "/issue",
                        Map.of("memberIds", List.of(b.getId()), "quantityPerMember", 1)));

        assertThat(results.stream().map(n -> n.path("code").asInt()).toList())
                .as("库存 1 时只能有一个请求成功").containsExactlyInAnyOrder(0, 2600);
        assertThat(jdbc.queryForObject(
                "select count(*) from member_coupon where coupon_template_id = ?", Long.class, templateId))
                .as("实际发出的券不能超过库存").isEqualTo(1L);
        assertThat(jdbc.queryForObject(
                "select issued_quantity from coupon_template where id = ?", Long.class, templateId))
                .as("模板计数必须与实际张数一致").isEqualTo(1L);
    }

    private List<JsonNode> race(java.util.concurrent.Callable<JsonNode> one,
                                java.util.concurrent.Callable<JsonNode> two) throws Exception {
        var pool = Executors.newFixedThreadPool(2);
        var gate = new CountDownLatch(1);
        try {
            var a = pool.submit(() -> { gate.await(); return one.call(); });
            var b = pool.submit(() -> { gate.await(); return two.call(); });
            gate.countDown();
            return List.of(a.get(20, TimeUnit.SECONDS), b.get(20, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(20, TimeUnit.SECONDS);
        }
    }

    private JsonNode raw(SysUserEntity user, String path, Object body) throws Exception {
        String response = mvc.perform(post(path)
                        .header("Authorization", "Bearer " + token(user))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(body)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }

    private String token(SysUserEntity u) {
        return jwt.generateToken(u.getId(), u.getUsername(), u.getRole().getCode(),
                u.getVenueId(), u.currentSessionVersion());
    }

    private VenueEntity venue() {
        VenueEntity v = new VenueEntity();
        v.setName("并发测试门店");
        v.setCode("COUPON-RACE-" + UUID.randomUUID().toString().substring(0, 8));
        v.setStatus("ACTIVE");
        return venues.saveAndFlush(v);
    }

    private SysUserEntity account(String roleCode, Long venueId) {
        SysUserEntity u = new SysUserEntity();
        var role = roles.findByCode(roleCode).orElseThrow();
        u.setUsername("coupon-" + UUID.randomUUID());
        u.setRealName(u.getUsername());
        u.setPasswordHash("unused-test-hash");
        u.setRoleId(role.getId());
        u.setRole(role);
        u.setVenueId(venueId);
        u.setStatus("ACTIVE");
        u.setMustChangePassword(false);
        u.setCoach(false);
        return users.saveAndFlush(u);
    }

    private MemberEntity member(VenueEntity venue, String suffix) {
        MemberEntity m = new MemberEntity();
        m.setMemberNo("C" + UUID.randomUUID().toString().substring(0, 10).toUpperCase());
        m.setRealName("并发会员" + suffix);
        m.setPhone("136" + String.format("%08d", Math.abs(UUID.randomUUID().hashCode()) % 100000000));
        m.setVenueId(venue.getId());
        m.setStatus("ACTIVE");
        return members.saveAndFlush(m);
    }
}
