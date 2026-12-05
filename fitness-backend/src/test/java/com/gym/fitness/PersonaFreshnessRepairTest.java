package com.gym.fitness;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gym.fitness.module.auth.entity.SysUserEntity;
import com.gym.fitness.module.auth.repository.SysUserRepository;
import com.gym.fitness.module.booking.entity.BookingEntity;
import com.gym.fitness.module.booking.repository.BookingRepository;
import com.gym.fitness.module.campaign.service.CampaignService;
import com.gym.fitness.module.campaign.dto.CampaignDtos.*;
import com.gym.fitness.module.persona.repository.PersonaSourceRepository;
import com.gym.fitness.module.persona.entity.MemberPersonaEntity;
import com.gym.fitness.common.exception.BusinessException;
import com.gym.fitness.module.course.entity.CourseEntity;
import com.gym.fitness.module.course.entity.CourseScheduleEntity;
import com.gym.fitness.module.course.repository.CourseRepository;
import com.gym.fitness.module.course.repository.CourseScheduleRepository;
import com.gym.fitness.module.member.entity.MemberEntity;
import com.gym.fitness.module.member.repository.MemberRepository;
import com.gym.fitness.module.organization.entity.VenueEntity;
import com.gym.fitness.module.organization.repository.RoleRepository;
import com.gym.fitness.module.organization.repository.VenueRepository;
import com.gym.fitness.module.persona.repository.MemberPersonaRepository;
import com.gym.fitness.module.persona.service.PersonaService;
import com.gym.fitness.security.JwtTokenProvider;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.mock.mockito.SpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.mockito.Mockito.*;

/** No test transaction: HTTP calls must commit through the production boundaries. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:persona_freshness_repair;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=ROLE",
        "spring.jpa.hibernate.ddl-auto=create-drop", "app.ai.enabled=false", "fitness.operations.enabled=false"})
@AutoConfigureMockMvc
class PersonaFreshnessRepairTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired VenueRepository venues;
    @Autowired RoleRepository roles;
    @Autowired SysUserRepository users;
    @Autowired MemberRepository members;
    @Autowired MemberPersonaRepository personas;
    @Autowired PersonaService persona;
    @Autowired CampaignService campaigns;
    @Autowired CourseRepository courses;
    @Autowired CourseScheduleRepository schedules;
    @Autowired BookingRepository bookings;
    @Autowired JwtTokenProvider jwt;
    @Autowired PlatformTransactionManager txManager;
    @SpyBean PersonaSourceRepository source;

    @Test void failedRefreshCannotSilentlyExcludeAnOldStageFromPreview() {
        var v = venue(); var m = member(v); staleSnapshot(m);
        doThrow(new IllegalStateException("fixture source unavailable")).when(source).orders(m.getId());
        try {
            assertThatThrownBy(() -> campaigns.preview(v.getId(), new AudienceRule("NEW", null, null, null, null)))
                    .isInstanceOf(BusinessException.class).hasMessageContaining("画像");
        } finally { reset(source); }
    }

    @Test void failedRefreshCannotSaveAnIncorrectCampaignAudience() {
        var v = venue(); var m = member(v); staleSnapshot(m);
        doThrow(new IllegalStateException("fixture source unavailable")).when(source).orders(m.getId());
        try {
            var request = new CampaignRequest("Freshness failure fixture", "CUSTOM", LocalDateTime.now(),
                    LocalDateTime.now().plusDays(1), new AudienceRule("NEW", null, null, null, null), null, null);
            assertThatThrownBy(() -> campaigns.create(v.getId(), 1L, request))
                    .isInstanceOf(BusinessException.class).hasMessageContaining("画像");
        } finally { reset(source); }
    }

    @Test void failedBatchRefreshMetadataSurvivesTheCallingTransactionRollback() {
        var v = venue(); var m = member(v); staleSnapshot(m);
        doThrow(new IllegalStateException("fixture source unavailable")).when(source).orders(m.getId());
        try {
            assertThatThrownBy(() -> new TransactionTemplate(txManager).executeWithoutResult(tx -> {
                persona.refreshStale(v.getId(), 1);
                throw new IllegalStateException("caller rollback");
            })).hasMessage("caller rollback");
            var p = personas.findByMemberId(m.getId()).orElseThrow();
            assertThat(p.getStale()).isTrue();
            assertThat(p.getLastRefreshAttemptAt()).isNotNull();
            assertThat(p.getLastRefreshError()).contains("fixture source unavailable");
        } finally { reset(source); }
    }

    @Test void previewRejectsRemainingStaleMembersEvenWhenTheirOldStageDoesNotMatch() {
        var v = venue();
        new TransactionTemplate(txManager).executeWithoutResult(tx -> {
            for (int i = 0; i < 501; i++) {
                var m = member(v); var p = new MemberPersonaEntity();
                p.setMemberId(m.getId()); p.setVenueId(v.getId()); p.setStage("CHURNED");
                p.setComputedAt(LocalDateTime.now()); p.setAlgorithmVersion(PersonaService.ALGORITHM_VERSION);
                p.setStale(true); personas.save(p);
            }
        });
        assertThatThrownBy(() -> campaigns.preview(v.getId(), new AudienceRule("NEW", null, null, null, null)))
                .isInstanceOf(BusinessException.class).hasMessageContaining("画像");
        // Limit is a refresh batch size, never permission to select from the unrefreshed tail.
        assertThat(personas.findAll().stream().filter(p -> v.getId().equals(p.getVenueId()) && p.getStale()).count())
                .isEqualTo(1);
    }

    @Test void previewReturnsRecomputedCommittedValues() {
        var v = venue(); var m = member(v); staleSnapshot(m);
        var preview = campaigns.preview(v.getId(), null);
        assertThat(preview.matched()).isEqualTo(1);
        assertThat(preview.sample().get(0).stage()).isEqualTo("NEW");
        assertThat(preview.sample().get(0).netPaidCents()).isZero();
        assertThat(personas.findByMemberId(m.getId()).orElseThrow().getStale()).isFalse();
    }

    @Test void previewIgnoresAlreadyManagedOldSnapshotAndPreservesPendingBusinessChanges() {
        var v = venue(); var m = member(v); staleSnapshot(m);
        new TransactionTemplate(txManager).executeWithoutResult(tx -> {
            assertThat(personas.findByMemberId(m.getId()).orElseThrow().getStage()).isEqualTo("CHURNED");
            var managedVenue = venues.findById(v.getId()).orElseThrow();
            managedVenue.setName("pending change survives preview");
            var preview = campaigns.preview(v.getId(), null);
            assertThat(preview.sample().get(0).stage()).isEqualTo("NEW");
            assertThat(preview.sample().get(0).netPaidCents()).isZero();
            // A change made after the nested query must still be tracked; clear() loses it.
            managedVenue.setName("change after preview survives commit");
        });
        assertThat(venues.findById(v.getId()).orElseThrow().getName()).isEqualTo("change after preview survives commit");
    }

    @Test void previewDoesNotCommitCallingTransactionBusinessChanges() {
        var v = venue(); var m = member(v); staleSnapshot(m);
        assertThatThrownBy(() -> new TransactionTemplate(txManager).executeWithoutResult(tx -> {
            venues.findById(v.getId()).orElseThrow().setName("must roll back");
            campaigns.preview(v.getId(), null);
            throw new IllegalStateException("force business rollback");
        })).isInstanceOf(IllegalStateException.class);
        assertThat(venues.findById(v.getId()).orElseThrow().getName()).isEqualTo("Freshness fixture");
    }

    @Test void assistantDisclosesStaleTimeAndFailedRefreshWithoutRecomputing() throws Exception {
        var v = venue(); var m = member(v); staleSnapshot(m);
        var p = personas.findByMemberId(m.getId()).orElseThrow();
        p.setLastRefreshAttemptAt(LocalDateTime.now().minusMinutes(1));
        p.setLastRefreshError("isolated fixture failure"); personas.saveAndFlush(p);
        var actor = user(v, "MANAGER");
        var body = ok(post("/api/v1/agent/query").contentType("application/json")
                .content(json.writeValueAsString(Map.of("tool", "personas", "arguments", Map.of()))), actor);
        var row = body.path("data").path("data").path("records").get(0);
        assertThat(row.path("memberId").asLong()).isEqualTo(m.getId());
        assertThat(row.has("fresh")).isTrue();
        assertThat(row.path("fresh").asBoolean()).isFalse();
        assertThat(row.path("computedAt").asText()).isNotBlank();
        assertThat(row.path("staleReason").asText()).isEqualTo("fixture source changed");
        assertThat(row.path("lastRefreshError").asText()).isEqualTo("isolated fixture failure");
        assertThat(row.path("lastRefreshAttemptAt").asText()).isNotBlank();
        assertThat(personas.findByMemberId(m.getId()).orElseThrow().getStage()).isEqualTo("CHURNED");
    }

    @Test void cancellationInvalidatesAndRepeatedCancellationDoesNotInvalidateAgain() throws Exception {
        var v = venue(); var m = member(v); var s = schedule(v); var b = booking(s, m, "BOOKED");
        persona.recompute(m.getId()); var actor = user(v, "MANAGER");
        ok(put("/api/v1/admin/bookings/" + b.getId() + "/cancel"), actor);
        assertStale(m);
        assertThat(persona.recompute(m.getId()).getCancelRate()).isEqualByComparingTo("100.00");
        ok(put("/api/v1/admin/bookings/" + b.getId() + "/cancel"), actor);
        assertThat(personas.findByMemberId(m.getId()).orElseThrow().getStale()).isFalse();
    }

    @Test void rebookingClearsOldCancellationAndInvalidatesPersona() throws Exception {
        var v = venue(); var m = member(v); var s = schedule(v); var b = booking(s, m, "CANCELLED");
        persona.recompute(m.getId());
        ok(post("/api/v1/admin/bookings").contentType("application/json")
                .content(json.writeValueAsString(Map.of("memberId", m.getId(), "scheduleId", s.getId()))), user(v, "MANAGER"));
        assertStale(m);
        assertThat(bookings.findById(b.getId()).orElseThrow().getCancelledAt()).isNull();
        assertThat(persona.recompute(m.getId()).getCancelRate()).isNull();
    }

    @Test void rejoiningWaitlistClearsOldCancellationAndInvalidatesPersona() throws Exception {
        var v = venue(); var m = member(v); var s = schedule(v); booking(s, m, "CANCELLED");
        s.setEnrolledCount(s.getMaxStudents()); schedules.saveAndFlush(s);
        var actor = user(v, "MEMBER"); m.setUserId(actor.getId()); members.saveAndFlush(m); persona.recompute(m.getId());
        ok(post("/api/v1/member/schedules/" + s.getId() + "/waitlist"), actor);
        assertStale(m);
        assertThat(persona.recompute(m.getId()).getCancelRate()).isNull();
    }

    @Test void invalidWaitlistCandidateCancellationInvalidatesThatMembersPersona() throws Exception {
        var v = venue(); var m = member(v); var waiting = member(v); var s = schedule(v);
        var b = booking(s, m, "BOOKED"); var w = booking(s, waiting, "WAITLISTED");
        waiting.setStatus("DISABLED"); members.saveAndFlush(waiting); persona.recompute(waiting.getId());
        ok(put("/api/v1/admin/bookings/" + b.getId() + "/cancel"), user(v, "MANAGER"));
        assertThat(bookings.findById(w.getId()).orElseThrow().getStatus()).isEqualTo("CANCELLED");
        assertStale(waiting);
    }

    @Test void successfulWaitlistPromotionInvalidatesThePromotedMembersPersona() throws Exception {
        var v = venue(); var m = member(v); var waiting = member(v); var s = schedule(v);
        var b = booking(s, m, "BOOKED"); var w = booking(s, waiting, "WAITLISTED"); persona.recompute(waiting.getId());
        ok(put("/api/v1/admin/bookings/" + b.getId() + "/cancel"), user(v, "MANAGER"));
        assertThat(bookings.findById(w.getId()).orElseThrow().getStatus()).isEqualTo("BOOKED");
        assertStale(waiting);
    }

    @Test void rejectedCrossVenueCancellationLeavesBookingAndPersonaUntouched() throws Exception {
        var v = venue(); var m = member(v); var b = booking(schedule(v), m, "BOOKED"); persona.recompute(m.getId());
        var body = response(put("/api/v1/admin/bookings/" + b.getId() + "/cancel"), user(venue(), "MANAGER"));
        assertThat(body.path("code").asInt()).isNotZero();
        assertThat(bookings.findById(b.getId()).orElseThrow().getStatus()).isEqualTo("BOOKED");
        assertThat(personas.findByMemberId(m.getId()).orElseThrow().getStale()).isFalse();
    }

    private void staleSnapshot(MemberEntity m) {
        persona.recompute(m.getId()); var p = personas.findByMemberId(m.getId()).orElseThrow();
        p.setStage("CHURNED"); p.setNetPaidCents(999999L); p.setStale(true); p.setStaleReason("fixture source changed");
        personas.saveAndFlush(p);
    }
    private void assertStale(MemberEntity m) { assertThat(personas.findByMemberId(m.getId()).orElseThrow().getStale()).isTrue(); }
    private String unique() { return UUID.randomUUID().toString(); }
    private VenueEntity venue() {
        var v = new VenueEntity(); v.setCode(unique()); v.setName("Freshness fixture"); v.setStatus("ACTIVE"); return venues.saveAndFlush(v);
    }
    private MemberEntity member(VenueEntity v) {
        var m = new MemberEntity(); m.setMemberNo(unique()); m.setRealName("Freshness fixture");
        m.setPhone("19900000000"); m.setVenueId(v.getId()); m.setStatus("ACTIVE"); return members.saveAndFlush(m);
    }
    private SysUserEntity user(VenueEntity v, String role) {
        var r = roles.findByCode(role).orElseThrow(); var u = new SysUserEntity(); u.setUsername("fresh-" + unique());
        u.setRealName("Freshness fixture"); u.setPasswordHash("isolated-unused"); u.setRoleId(r.getId()); u.setRole(r);
        u.setVenueId(v.getId()); u.setStatus("ACTIVE"); u.setMustChangePassword(false); return users.saveAndFlush(u);
    }
    private CourseScheduleEntity schedule(VenueEntity v) {
        var c = new CourseEntity(); c.setName("Freshness fixture"); c.setType("GROUP"); c.setVenueId(v.getId());
        c.setStatus("ACTIVE"); c.setDurationMinutes(60); c.setMaxCapacity(20); c = courses.saveAndFlush(c);
        var s = new CourseScheduleEntity(); s.setCourseId(c.getId()); s.setVenueId(v.getId()); s.setStatus("SCHEDULED");
        s.setCoachName("Freshness fixture"); s.setScheduledStartTime(LocalDateTime.now().plusDays(3));
        s.setScheduledEndTime(LocalDateTime.now().plusDays(3).plusHours(1)); s.setMaxStudents(20); s.setEnrolledCount(1);
        return schedules.saveAndFlush(s);
    }
    private BookingEntity booking(CourseScheduleEntity s, MemberEntity m, String status) {
        var b = new BookingEntity(); b.setScheduleId(s.getId()); b.setMemberId(m.getId()); b.setStatus(status);
        b.setBookedAt(LocalDateTime.now()); if ("WAITLISTED".equals(status)) b.setWaitlistPosition(1);
        if ("CANCELLED".equals(status)) b.setCancelledAt(LocalDateTime.now().minusDays(1)); return bookings.saveAndFlush(b);
    }
    private JsonNode ok(MockHttpServletRequestBuilder request, SysUserEntity actor) throws Exception {
        var body = response(request, actor); assertThat(body.path("code").asInt()).as(body.toString()).isZero(); return body;
    }
    private JsonNode response(MockHttpServletRequestBuilder request, SysUserEntity actor) throws Exception {
        String token = jwt.generateToken(actor.getId(), actor.getUsername(), actor.getRole().getCode(), actor.getVenueId(), actor.currentSessionVersion());
        return json.readTree(mvc.perform(request.header("Authorization", "Bearer " + token)).andReturn().getResponse().getContentAsString());
    }
}
