package com.gym.fitness;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gym.fitness.module.auth.entity.SysUserEntity;
import com.gym.fitness.module.auth.repository.SysUserRepository;
import com.gym.fitness.module.booking.entity.BookingEntity;
import com.gym.fitness.module.booking.repository.BookingRepository;
import com.gym.fitness.module.commercial.entity.MembershipProductEntity;
import com.gym.fitness.module.commercial.entity.SalesOrderEntity;
import com.gym.fitness.module.commercial.repository.MembershipProductRepository;
import com.gym.fitness.module.commercial.repository.SalesOrderRepository;
import com.gym.fitness.module.course.entity.CourseEntity;
import com.gym.fitness.module.course.entity.CourseScheduleEntity;
import com.gym.fitness.module.course.repository.CourseRepository;
import com.gym.fitness.module.course.repository.CourseScheduleRepository;
import com.gym.fitness.module.member.entity.MemberEntity;
import com.gym.fitness.module.member.repository.MemberRepository;
import com.gym.fitness.module.organization.entity.VenueEntity;
import com.gym.fitness.module.organization.repository.RoleRepository;
import com.gym.fitness.module.organization.repository.VenueRepository;
import com.gym.fitness.security.JwtTokenProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 数据大屏接口：结构完整、门店隔离、权限门槛、今日口径准确。
 *
 * <p>大屏是给领导和评委看的「唯一一屏」，数字一旦错会比没有更糟，
 * 所以这里用一家独立门店把今天的所有数字精确断言到底。</p>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:bigscreen;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=ROLE",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "app.ai.enabled=false",
        "fitness.operations.enabled=false"})
@AutoConfigureMockMvc
class BigScreenIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired VenueRepository venues;
    @Autowired RoleRepository roles;
    @Autowired SysUserRepository users;
    @Autowired MemberRepository members;
    @Autowired CourseRepository courses;
    @Autowired CourseScheduleRepository schedules;
    @Autowired BookingRepository bookings;
    @Autowired SalesOrderRepository orders;
    @Autowired MembershipProductRepository products;
    @Autowired JwtTokenProvider jwt;

    private static final String URL = "/api/v1/admin/analytics/bigscreen";

    @Test
    @DisplayName("超管看全部门店：返回完整结构，且门店下拉里有所有门店")
    void superAdminGetsWholeDashboard() throws Exception {
        VenueEntity v = newVenue("BS-ALL");
        newMember(v, "全量会员");

        JsonNode data = ok(get(URL), superAdmin());

        assertThat(data.path("venueName").asText()).isNotBlank();
        assertThat(data.path("venueOptions").size()).isGreaterThanOrEqualTo(1);
        assertThat(data.path("kpi").path("totalMembers").asLong()).isGreaterThanOrEqualTo(1);
        // 结构完整性：前端所有图表都要有数据可画
        assertThat(data.path("stages").size()).isGreaterThanOrEqualTo(6);
        assertThat(data.path("ageBuckets").size()).isEqualTo(6);
        assertThat(data.path("revenueTrend").size()).isEqualTo(12);
        assertThat(data.path("visitTrend").size()).isEqualTo(14);
        assertThat(data.path("channels").size()).isEqualTo(5);
        assertThat(data.has("gender")).isTrue();
    }

    @Test
    @DisplayName("店长只看本店：别家会员与营收不能混进大屏")
    void managerOnlySeesOwnVenue() throws Exception {
        VenueEntity mine = newVenue("BS-MINE");
        VenueEntity other = newVenue("BS-OTHER");
        newMember(mine, "本店会员一");
        newMember(mine, "本店会员二");
        newMember(other, "别店会员");
        newMember(other, "别店会员二");

        JsonNode data = ok(get(URL).param("venueId", String.valueOf(other.getId())), account("MANAGER", mine.getId()));

        // 哪怕硬传别家 venueId，也只看自己门店
        assertThat(data.path("kpi").path("totalMembers").asLong()).isEqualTo(2);
        assertThat(data.path("venueName").asText()).contains("BS-MINE");
        // 店长看不到全门店对比与门店下拉
        assertThat(data.path("venueCompare").size()).isZero();
        assertThat(data.path("venueOptions").size()).isZero();
    }

    @Test
    @DisplayName("没有看板权限的账号（教练/销售）访问大屏要吃 403")
    void nonDashboardRoleIsForbidden() throws Exception {
        VenueEntity v = newVenue("BS-AUTH");

        mvc.perform(get(URL).header("Authorization", "Bearer " + token(account("COACH", v.getId()))))
                .andExpect(status().isForbidden());
        mvc.perform(get(URL).header("Authorization", "Bearer " + token(account("SALES", v.getId()))))
                .andExpect(status().isForbidden());
    }

    @Test
    @DisplayName("今日口径：今天排了 1 节课、到场 1 人、成交 1 单，看板就得是这些数")
    void todaysNumbersAreExact() throws Exception {
        VenueEntity v = newVenue("BS-TODAY");
        SysUserEntity manager = account("MANAGER", v.getId());
        MemberEntity m = newMember(v, "今日会员");
        Product p = product(v, "月卡", new BigDecimal("299.00"));

        // 今天的课（已结束一点）+ 一条已签到预约
        LocalDateTime start = LocalDateTime.now().minusMinutes(30);
        CourseScheduleEntity s = schedule(v, m, start, 10);
        BookingEntity b = new BookingEntity();
        b.setScheduleId(s.getId());
        b.setMemberId(m.getId());
        b.setStatus("ATTENDED");
        b.setBookedAt(start.minusHours(3));
        b.setCheckedInAt(start.minusMinutes(5));
        bookings.saveAndFlush(b);

        // 今天的已付订单
        SalesOrderEntity o = new SalesOrderEntity();
        o.setOrderNo("BS" + UUID.randomUUID().toString().substring(0, 12));
        o.setOrderType("NEW");
        o.setMemberId(m.getId());
        o.setProductId(p.id());
        o.setVenueId(v.getId());
        o.setOriginalAmount(new BigDecimal("299.00"));
        o.setPaidAmount(new BigDecimal("299.00"));
        o.setRefundedAmount(BigDecimal.ZERO);
        o.setStatus("PAID");
        o.setPaymentMethod("WECHAT");
        o.setPaidAt(LocalDateTime.now());
        orders.saveAndFlush(o);

        JsonNode kpi = ok(get(URL), manager).path("kpi");

        assertThat(kpi.path("todaySchedules").asLong()).isEqualTo(1);
        assertThat(kpi.path("todayBookings").asLong()).isEqualTo(1);
        assertThat(kpi.path("todayVisits").asLong()).isEqualTo(1);
        assertThat(kpi.path("todayRevenue").asDouble()).isEqualTo(299.0);
        assertThat(kpi.path("monthRevenue").asDouble()).isEqualTo(299.0);
        assertThat(kpi.path("totalMembers").asLong()).isEqualTo(1);
        assertThat(kpi.path("newThisMonth").asLong()).isEqualTo(1);
        assertThat(kpi.path("attendanceRate").asDouble()).isEqualTo(100.0);
        // 最近 12 个月里本月这一格必须有该笔营收
        JsonNode trend = ok(get(URL), manager).path("revenueTrend");
        assertThat(trend.get(trend.size() - 1).path("revenue").asDouble()).isEqualTo(299.0);
    }

    @Test
    @DisplayName("最近 14 天趋势：今天的到场/预约要落进最后一天那一格")
    void visitTrendContainsToday() throws Exception {
        VenueEntity v = newVenue("BS-TREND");
        SysUserEntity manager = account("MANAGER", v.getId());
        MemberEntity m = newMember(v, "趋势会员");
        CourseScheduleEntity s = schedule(v, m, LocalDateTime.now().minusMinutes(20), 10);
        BookingEntity b = new BookingEntity();
        b.setScheduleId(s.getId());
        b.setMemberId(m.getId());
        b.setStatus("ATTENDED");
        b.setBookedAt(LocalDateTime.now().minusHours(2));
        b.setCheckedInAt(LocalDateTime.now().minusMinutes(5));
        bookings.saveAndFlush(b);

        JsonNode trend = ok(get(URL), manager).path("visitTrend");
        assertThat(trend.size()).isEqualTo(14);
        JsonNode today = trend.get(trend.size() - 1);
        assertThat(today.path("visits").asLong()).isEqualTo(1);
        assertThat(today.path("bookings").asLong()).isEqualTo(1);
    }

    /* ======================= 辅助 ======================= */

    private JsonNode ok(MockHttpServletRequestBuilder builder, SysUserEntity user) throws Exception {
        String body = mvc.perform(builder.header("Authorization", "Bearer " + token(user)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode node = json.readTree(body);
        assertThat(node.path("code").asInt()).as(node.path("message").asText()).isZero();
        return node.path("data");
    }

    private VenueEntity newVenue(String prefix) {
        VenueEntity v = new VenueEntity();
        v.setName("测试门店 " + prefix);
        v.setCode(prefix + "-" + UUID.randomUUID().toString().substring(0, 8));
        v.setStatus("ACTIVE");
        return venues.saveAndFlush(v);
    }

    private SysUserEntity account(String roleCode, Long venueId) {
        SysUserEntity u = new SysUserEntity();
        var role = roles.findByCode(roleCode).orElseThrow();
        u.setUsername("bs-" + UUID.randomUUID());
        u.setRealName("大屏测试-" + roleCode);
        u.setPasswordHash("unused-test-hash");
        u.setRoleId(role.getId());
        u.setRole(role);
        u.setVenueId(venueId);
        u.setStatus("ACTIVE");
        u.setMustChangePassword(false);
        u.setCoach(false);
        return users.saveAndFlush(u);
    }

    private SysUserEntity superAdmin() {
        return account("SUPER_ADMIN", venues.findAll().stream().findFirst().map(VenueEntity::getId).orElse(null));
    }

    private String token(SysUserEntity u) {
        return jwt.generateToken(u.getId(), u.getUsername(), u.getRole().getCode(), u.getVenueId(), u.currentSessionVersion());
    }

    private MemberEntity newMember(VenueEntity venue, String name) {
        MemberEntity m = new MemberEntity();
        m.setMemberNo("B" + UUID.randomUUID().toString().substring(0, 10).toUpperCase());
        m.setRealName(name);
        m.setPhone("135" + String.format("%08d", Math.abs(UUID.randomUUID().hashCode()) % 100000000));
        m.setVenueId(venue.getId());
        m.setStatus("ACTIVE");
        m.setGender("男");
        return members.saveAndFlush(m);
    }

    private CourseScheduleEntity schedule(VenueEntity v, MemberEntity m, LocalDateTime start, int cap) {
        CourseEntity c = new CourseEntity();
        c.setName("大屏测试课");
        c.setType("GROUP");
        c.setVenueId(v.getId());
        c.setStatus("ACTIVE");
        c.setDurationMinutes(45);
        c.setMaxCapacity(cap);
        c.setFee(BigDecimal.ZERO);
        c = courses.saveAndFlush(c);

        CourseScheduleEntity s = new CourseScheduleEntity();
        s.setCourseId(c.getId());
        s.setVenueId(v.getId());
        s.setScheduledStartTime(start);
        s.setScheduledEndTime(start.plusMinutes(45));
        s.setMaxStudents(cap);
        s.setEnrolledCount(0);
        s.setStatus(start.isBefore(LocalDateTime.now()) ? "COMPLETED" : "SCHEDULED");
        return schedules.saveAndFlush(s);
    }

    private Product product(VenueEntity v, String name, BigDecimal price) {
        MembershipProductEntity p = new MembershipProductEntity();
        p.setName(name);
        p.setCategory("CARD");
        p.setProductType("MONTH_CARD");
        p.setValidityDays(30);
        p.setTotalUses(0);
        p.setPrice(price);
        p.setVenueId(v.getId());
        p.setStatus("ACTIVE");
        return new Product(products.saveAndFlush(p).getId(), name);
    }

    private record Product(Long id, String name) {
    }
}
