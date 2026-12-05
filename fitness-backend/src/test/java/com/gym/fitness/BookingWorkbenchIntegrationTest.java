package com.gym.fitness;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gym.fitness.module.auth.entity.SysUserEntity;
import com.gym.fitness.module.auth.repository.SysUserRepository;
import com.gym.fitness.module.booking.entity.BookingEntity;
import com.gym.fitness.module.booking.repository.BookingRepository;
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
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

/** The admin table must page in SQL, without weakening the original role/venue scope. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:booking_workbench;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=ROLE",
        "spring.jpa.hibernate.ddl-auto=create-drop", "spring.jpa.properties.hibernate.generate_statistics=true",
        "app.ai.enabled=false", "fitness.operations.enabled=false"})
@AutoConfigureMockMvc
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class BookingWorkbenchIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired VenueRepository venues;
    @Autowired RoleRepository roles;
    @Autowired SysUserRepository users;
    @Autowired MemberRepository members;
    @Autowired CourseRepository courses;
    @Autowired CourseScheduleRepository schedules;
    @Autowired BookingRepository bookings;
    @Autowired JwtTokenProvider jwt;
    @Autowired PlatformTransactionManager transactions;
    @Autowired EntityManagerFactory emf;
    SysUserEntity admin, manager, coach, memberUser;
    Long venueA;
    long initialTotal, initialBooked, initialAttended, initialCancelled;

    @BeforeAll void fixtures() {
        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            // The normal non-prod initializer supplies its own history. Keep that real baseline
            // instead of pretending the application starts with an empty booking table.
            initialTotal = bookings.count();
            initialBooked = bookings.countByStatus("BOOKED");
            initialAttended = bookings.countByStatus("ATTENDED");
            initialCancelled = bookings.countByStatus("CANCELLED");
            var a = venue("A"); var b = venue("B"); venueA = a.getId();
            admin = user("SUPER_ADMIN", a.getId()); manager = user("MANAGER", a.getId());
            coach = user("COACH", a.getId()); memberUser = user("MEMBER", a.getId());
            var otherCoach = user("COACH", a.getId());
            var past = schedule(a, coach, "力量100%", -3);
            var future = schedule(a, otherCoach, "瑜伽", 3);
            var overdue = schedule(a, coach, "历史待核销", -2);
            // Deliberately reuse the same coach id at another venue: scope must still exclude it.
            var foreign = schedule(b, coach, "异店课程", 3);
            for (int i = 0; i < 120; i++) {
                var m = member(a, "访客" + i);
                booking(m, i < 80 ? past : i < 110 ? future : overdue,
                        i < 80 ? "ATTENDED" : i < 110 ? "CANCELLED" : "BOOKED", i);
            }
            for (int i = 0; i < 5; i++) booking(member(b, "异店" + i), foreign, "BOOKED", 200 + i);
        });
    }

    @Test void firstPageIsBoundedAndSummaryCountsAllAccessibleRows() throws Exception {
        var stats = emf.unwrap(SessionFactory.class).getStatistics(); stats.clear();
        JsonNode d = workbench(admin, "?page=1&size=20");
        assertThat(d.path("records").size()).isEqualTo(20);
        assertThat(d.path("total").asLong()).isEqualTo(initialTotal + 125);
        assertThat(d.path("summary").path("total").asLong()).isEqualTo(initialTotal + 125);
        assertThat(d.path("summary").path("booked").asLong()).isEqualTo(initialBooked + 15);
        assertThat(d.path("summary").path("attended").asLong()).isEqualTo(initialAttended + 80);
        assertThat(stats.getPrepareStatementCount()).as("No per-row member/schedule queries").isLessThanOrEqualTo(10);
        assertThat(d.path("records").get(0).path("member").has("phone")).isFalse();
    }

    @Test void nextPageDoesNotRepeatRowsAndFiltersApplyBeforePaging() throws Exception {
        JsonNode first = workbench(admin, "?page=1&size=20");
        JsonNode next = workbench(admin, "?page=2&size=20");
        var ids = new HashSet<Long>(); first.path("records").forEach(n -> ids.add(n.path("id").asLong()));
        next.path("records").forEach(n -> assertThat(ids).doesNotContain(n.path("id").asLong()));
        var cancelled = workbench(admin, "?page=2&size=25&status=CANCELLED");
        assertThat(cancelled.path("total").asLong()).isEqualTo(initialCancelled + 30);
        assertThat(cancelled.path("records").size()).isEqualTo((int)Math.min(25, initialCancelled + 5));
        assertThat(cancelled.path("summary").path("total").asLong()).isEqualTo(initialTotal + 125);
    }

    @Test void keywordMatchesAcrossAllPagesAndEscapesSqlWildcards() throws Exception {
        var named = workbench(admin, "?keyword=" + java.net.URLEncoder.encode("访客119", java.nio.charset.StandardCharsets.UTF_8));
        assertThat(named.path("total").asLong()).isEqualTo(1);
        assertThat(named.path("records").get(0).path("member").path("realName").asText()).isEqualTo("访客119");
        var percent = workbench(admin, "?keyword=%25");
        assertThat(percent.path("total").asLong()).isEqualTo(80);
    }

    @Test void managerAndCoachKeepBothVenueAndCoachBoundaries() throws Exception {
        var own = workbench(manager, "?page=1&size=100");
        assertThat(own.path("total").asLong()).isEqualTo(120);
        var mine = workbench(coach, "?page=1&size=100");
        assertThat(mine.path("total").asLong()).isEqualTo(90);
        for (var row : mine.path("records")) {
            assertThat(row.path("schedule").path("venueId").asLong()).isEqualTo(venueA);
            assertThat(row.path("schedule").path("coachId").asLong()).isEqualTo(coach.getId());
        }
    }

    @Test void pageBoundsEmptyResultsAndMemberDenialAreExplicit() throws Exception {
        var bounded = workbench(admin, "?page=0&size=10000");
        assertThat(bounded.path("page").asInt()).isEqualTo(1);
        assertThat(bounded.path("size").asInt()).isEqualTo(100);
        assertThat(bounded.path("records").size()).isEqualTo(100);
        assertThat(workbench(admin, "?keyword=not-a-real-booking").path("records").size()).isZero();
        var response = mvc.perform(get("/api/v1/admin/bookings/workbench").header("Authorization", "Bearer " + token(memberUser))).andReturn().getResponse();
        assertThat(json.readTree(response.getContentAsString()).path("code").asInt()).isEqualTo(1003);
    }

    @Test void overdueReadsOnlyRelevantRowsWithoutPerBookingQueries() throws Exception {
        var stats = emf.unwrap(SessionFactory.class).getStatistics(); stats.clear();
        var response = mvc.perform(get("/api/v1/admin/bookings/overdue").header("Authorization", "Bearer " + token(coach))).andReturn().getResponse();
        var body = json.readTree(response.getContentAsString());
        assertThat(body.path("code").asInt()).isZero();
        assertThat(body.path("data").size()).isEqualTo(10);
        assertThat(stats.getPrepareStatementCount()).as("Overdue preview must not reload all booking history").isLessThanOrEqualTo(10);
    }

    private JsonNode workbench(SysUserEntity actor, String suffix) throws Exception {
        var request = get("/api/v1/admin/bookings/workbench");
        for (String part : suffix.substring(1).split("&")) {
            String[] pair = part.split("=", 2);
            request.param(pair[0], java.net.URLDecoder.decode(pair[1], java.nio.charset.StandardCharsets.UTF_8));
        }
        var response = mvc.perform(request.header("Authorization", "Bearer " + token(actor))).andReturn().getResponse();
        var body = json.readTree(response.getContentAsString());
        assertThat(body.path("code").asInt()).as(body.path("message").asText()).isZero();
        return body.path("data");
    }
    private String token(SysUserEntity u) { return jwt.generateToken(u.getId(), u.getUsername(), u.getRole().getCode(), u.getVenueId(), u.currentSessionVersion()); }
    private VenueEntity venue(String suffix) { var v = new VenueEntity(); v.setName("分页" + suffix); v.setCode(UUID.randomUUID().toString()); v.setStatus("ACTIVE"); return venues.saveAndFlush(v); }
    private SysUserEntity user(String role, Long venue) { var u = new SysUserEntity(); var r = roles.findByCode(role).orElseThrow(); u.setUsername("page-" + UUID.randomUUID()); u.setRealName("分页教练" + role); u.setRoleId(r.getId()); u.setRole(r); u.setVenueId(venue); u.setPasswordHash("not-a-login-password"); u.setStatus("ACTIVE"); u.setMustChangePassword(false); return users.saveAndFlush(u); }
    private MemberEntity member(VenueEntity v, String name) { var m = new MemberEntity(); m.setMemberNo(UUID.randomUUID().toString()); m.setRealName(name); m.setPhone("19900000000"); m.setVenueId(v.getId()); m.setStatus("ACTIVE"); return members.saveAndFlush(m); }
    private CourseScheduleEntity schedule(VenueEntity v, SysUserEntity coach, String name, int days) { var c = new CourseEntity(); c.setName(name); c.setType("GROUP"); c.setVenueId(v.getId()); c.setStatus("ACTIVE"); c.setDurationMinutes(60); c.setMaxCapacity(300); c = courses.saveAndFlush(c); var s = new CourseScheduleEntity(); s.setCourseId(c.getId()); s.setCoachId(coach.getId()); s.setCoachName(coach.getRealName()); s.setVenueId(v.getId()); s.setScheduledStartTime(LocalDateTime.now().plusDays(days)); s.setScheduledEndTime(LocalDateTime.now().plusDays(days).plusHours(1)); s.setStatus("SCHEDULED"); s.setMaxStudents(300); s.setEnrolledCount(0); return schedules.saveAndFlush(s); }
    private void booking(MemberEntity m, CourseScheduleEntity s, String status, int n) { var b = new BookingEntity(); b.setMemberId(m.getId()); b.setScheduleId(s.getId()); b.setStatus(status); b.setBookedAt(LocalDateTime.now().minusDays(10).plusMinutes(n)); bookings.saveAndFlush(b); }
}
