package com.gym.fitness;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.gym.fitness.module.auth.entity.SysUserEntity;
import com.gym.fitness.module.auth.repository.SysUserRepository;
import com.gym.fitness.module.commercial.entity.MemberEntitlementEntity;
import com.gym.fitness.module.commercial.entity.SalesOrderEntity;
import com.gym.fitness.module.campaign.entity.CampaignEntity;
import com.gym.fitness.module.campaign.repository.CampaignIssueRepository;
import com.gym.fitness.module.campaign.repository.CampaignRepository;
import com.gym.fitness.module.campaign.service.CampaignService;
import com.gym.fitness.module.coupon.entity.CouponTemplateEntity;
import com.gym.fitness.module.coupon.repository.CouponTemplateRepository;
import com.gym.fitness.module.member.entity.MemberEntity;
import com.gym.fitness.module.member.repository.MemberRepository;
import com.gym.fitness.module.organization.entity.VenueEntity;
import com.gym.fitness.module.organization.repository.RoleRepository;
import com.gym.fitness.module.organization.repository.VenueRepository;
import com.gym.fitness.module.persona.entity.MemberPersonaTagEntity;
import com.gym.fitness.module.persona.repository.MemberPersonaRepository;
import com.gym.fitness.module.persona.repository.MemberPersonaTagRepository;
import com.gym.fitness.module.persona.service.PersonaService;
import com.gym.fitness.security.JwtTokenProvider;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 会员画像 + 营销活动的端到端验证。
 *
 * <p>两个功能是同一件事的两半：画像负责「谁值得找」，活动负责「找到之后做什么」。
 * 这里重点守住三件事：画像口径不漂移、活动只能在本店范围内操作、重复发放不会重复扣券。</p>
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:persona_campaign;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=ROLE",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "app.ai.enabled=false",
        "fitness.operations.enabled=false"})
@AutoConfigureMockMvc
@Transactional
class PersonaCampaignIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired VenueRepository venues;
    @Autowired RoleRepository roles;
    @Autowired SysUserRepository users;
    @Autowired MemberRepository members;
    @Autowired CouponTemplateRepository templates;
    @Autowired CampaignRepository campaigns;
    @Autowired CampaignIssueRepository issues;
    @Autowired CampaignService campaignService;
    @Autowired PersonaService personaService;
    @Autowired MemberPersonaRepository personas;
    @Autowired MemberPersonaTagRepository personaTags;
    @Autowired JwtTokenProvider jwt;
    @Autowired com.gym.fitness.module.commercial.repository.SalesOrderRepository orders;
    @Autowired com.gym.fitness.module.finance.repository.RefundApplicationRepository refunds;
    @Autowired com.gym.fitness.module.commercial.repository.AccessGrantRepository accessGrants;
    @Autowired com.gym.fitness.module.finance.repository.EntitlementValueAccountRepository valueAccounts;
    @Autowired com.gym.fitness.module.commercial.repository.MembershipProductRepository products;
    @Autowired com.gym.fitness.module.commercial.repository.MemberEntitlementRepository entitlements;

    /* ======================= 画像 ======================= */

    @Test
    @DisplayName("训练目标代码要归一：库里存 FAT_LOSS，画像标签应命中「减脂中」")
    void trainingGoalCodeReachesTheScoringRules() {
        VenueEntity venue = newVenue("PERSONA-GOAL");
        MemberEntity m = newMember(venue, "减脂学员", "FAT_LOSS");

        personaService.recompute(m.getId());

        List<String> codes = personaTags.findByMemberId(m.getId()).stream()
                .map(MemberPersonaTagEntity::getTagCode).toList();
        assertThat(codes).contains("GOAL_FAT_LOSS");
    }

    @Test
    @DisplayName("没有画像的会员查详情时就地补算，不能报「画像不存在」")
    void detailComputesMissingPersonaOnDemand() {
        VenueEntity venue = newVenue("PERSONA-LAZY");
        MemberEntity m = newMember(venue, "未算过画像", "MUSCLE_GAIN");
        assertThat(personas.findByMemberId(m.getId())).isEmpty();

        var view = personaService.detail(m.getId());

        assertThat(view.memberName()).isEqualTo("未算过画像");
        assertThat(view.compositeScore()).isBetween(0, 100);
        assertThat(view.reasons()).hasSize(5);
        assertThat(personas.findByMemberId(m.getId())).isPresent();
        assertThat(view.tags()).anyMatch(t -> "GOAL_MUSCLE".equals(t.code()));
    }

    @Test
    @DisplayName("画像检索按门店隔离：本店列表里不能出现别的店会员")
    void personaSearchStaysInsideTheVenue() {
        VenueEntity mine = newVenue("PERSONA-MINE");
        VenueEntity other = newVenue("PERSONA-OTHER");
        MemberEntity a = newMember(mine, "本店会员", "FAT_LOSS");
        MemberEntity b = newMember(other, "外店会员", "FAT_LOSS");
        personaService.recompute(a.getId());
        personaService.recompute(b.getId());

        var page = personaService.search(mine.getId(), null, null, null, null, null,
                org.springframework.data.domain.PageRequest.of(0, 50));

        assertThat(page.getContent()).extracting(c -> c.memberId()).contains(a.getId()).doesNotContain(b.getId());
        assertThat(personaService.search(mine.getId(), "NEW", null, null, null, null,
                org.springframework.data.domain.PageRequest.of(0, 50)).getTotalElements()).isEqualTo(1);
    }

    @Test
    @DisplayName("概览数字必须等于逐条统计，聚合与明细不能两套口径")
    void overviewMatchesRowByRowCounts() {
        VenueEntity venue = newVenue("PERSONA-OVERVIEW");
        for (int i = 0; i < 4; i++) {
            personaService.recompute(newMember(venue, "概览会员" + i, "ENDURANCE").getId());
        }

        var overview = personaService.overview(venue.getId());

        assertThat(overview.total()).isEqualTo(4);
        assertThat(overview.stages()).allSatisfy(s -> assertThat(s.count()).isGreaterThanOrEqualTo(0));
        assertThat(overview.stages().stream().mapToLong(s -> s.count()).sum()).isEqualTo(4);
        assertThat(personas.countByVenueId(venue.getId())).isEqualTo(4);
    }

    /* ======================= 活动 ======================= */

    @Test
    @DisplayName("活动完整闭环：预览人群 → 建草稿 → 绑券开始 → 发放 → 重复发放不重复扣券 → 结束")
    void campaignRunsFromAudiencePreviewToEnd() throws Exception {
        VenueEntity venue = newVenue("CAMP-FLOW");
        SysUserEntity manager = account("MANAGER", venue.getId());
        List<MemberEntity> audience = seedAudience(venue, 5);
        CouponTemplateEntity coupon = couponTemplate(venue.getId());

        // 1. 预览：人数与说明必须对得上
        JsonNode preview = ok(post("/api/v1/admin/campaigns/preview"), manager,
                Map.of("stage", "NEW"));
        assertThat(preview.path("matched").asLong()).isEqualTo(5);
        assertThat(preview.path("sample")).isNotEmpty();
        assertThat(preview.path("explanation").asText()).contains("阶段=新客");

        // 2. 建草稿：人群人数落库，状态 DRAFT
        JsonNode created = ok(post("/api/v1/admin/campaigns"), manager, Map.of(
                "name", "新客首课礼",
                "type", "CUSTOM",
                "startAt", LocalDateTime.now().minusHours(1).toString(),
                "endAt", LocalDateTime.now().plusDays(30).toString(),
                "audience", Map.of("stage", "NEW"),
                "couponTemplateId", coupon.getId()));
        long campaignId = created.path("id").asLong();
        assertThat(created.path("status").asText()).isEqualTo("DRAFT");
        assertThat(created.path("audienceCount").asInt()).isEqualTo(5);

        // 3. 未开始不能发放
        assertThat(code(post("/api/v1/admin/campaigns/" + campaignId + "/issue"), manager))
                .isEqualTo(2600);

        // 4. 开始活动
        JsonNode active = ok(post("/api/v1/admin/campaigns/" + campaignId + "/activate"), manager, Map.of());
        assertThat(active.path("status").asText()).isEqualTo("ACTIVE");

        // 5. 发放：5 人各 1 张
        JsonNode issued = ok(post("/api/v1/admin/campaigns/" + campaignId + "/issue"), manager, Map.of());
        assertThat(issued.path("issued").asLong()).isEqualTo(5);
        assertThat(issued.path("skipped").asLong()).isZero();

        // 5.1 发放名单能查到每个人和券状态（复盘入口）
        JsonNode roster = ok(get("/api/v1/admin/campaigns/" + campaignId + "/issues"), manager, null);
        assertThat(roster).hasSize(5);
        assertThat(roster.get(0).path("memberName").asText()).isNotBlank();
        assertThat(roster.get(0).path("couponStatusLabel").asText()).isEqualTo("未使用");
        assertThat(roster.get(0).path("issuedAt").asText()).isNotBlank();

        // 6. 再点一次：全部已发过，不能再扣券
        JsonNode again = ok(post("/api/v1/admin/campaigns/" + campaignId + "/issue"), manager, Map.of());
        assertThat(again.path("issued").asLong()).isZero();
        assertThat(again.path("skipped").asLong()).isEqualTo(5);
        assertThat(campaigns.findById(campaignId).orElseThrow().getStatus()).isEqualTo(CampaignEntity.STATUS_ACTIVE);

        // 7. 结束活动后不允许再发放
        JsonNode ended = ok(post("/api/v1/admin/campaigns/" + campaignId + "/end"), manager, Map.of());
        assertThat(ended.path("status").asText()).isEqualTo("ENDED");
        assertThat(code(post("/api/v1/admin/campaigns/" + campaignId + "/issue"), manager)).isEqualTo(2600);

        // 8. 发券记录条数 = 人群人数，一券一行
        assertThat(issues.countByCampaignId(campaignId)).isEqualTo(audience.size());
    }

    @Test
    @DisplayName("人群为空的活动不能开始：宁可拦住，也不要发一场没人收的活动")
    void campaignWithEmptyAudienceCannotStart() throws Exception {
        VenueEntity venue = newVenue("CAMP-EMPTY");
        SysUserEntity manager = account("MANAGER", venue.getId());
        CouponTemplateEntity coupon = couponTemplate(venue.getId());

        JsonNode created = ok(post("/api/v1/admin/campaigns"), manager, Map.of(
                "name", "空人群活动",
                "startAt", LocalDateTime.now().minusHours(1).toString(),
                "endAt", LocalDateTime.now().plusDays(3).toString(),
                "audience", Map.of("stage", "CHURNED"),
                "couponTemplateId", coupon.getId()));
        assertThat(created.path("audienceCount").asInt()).isZero();

        JsonNode rejected = call(post("/api/v1/admin/campaigns/" + created.path("id").asLong() + "/activate"),
                manager, Map.of());
        assertThat(rejected.path("code").asInt()).isEqualTo(2600);
        assertThat(rejected.path("message").asText()).contains("没有匹配的会员");
    }

    @Test
    @DisplayName("同一张券模板不能同时挂在两个活动上，避免复盘互相串数")
    void couponTemplateCannotBeReusedAcrossCampaigns() throws Exception {
        VenueEntity venue = newVenue("CAMP-COUPON");
        SysUserEntity manager = account("MANAGER", venue.getId());
        seedAudience(venue, 2);
        CouponTemplateEntity coupon = couponTemplate(venue.getId());

        ok(post("/api/v1/admin/campaigns"), manager, Map.of(
                "name", "活动甲",
                "startAt", LocalDateTime.now().toString(),
                "endAt", LocalDateTime.now().plusDays(5).toString(),
                "audience", Map.of("stage", "NEW"),
                "couponTemplateId", coupon.getId()));

        JsonNode rejected = call(post("/api/v1/admin/campaigns"), manager, Map.of(
                "name", "活动乙",
                "startAt", LocalDateTime.now().toString(),
                "endAt", LocalDateTime.now().plusDays(5).toString(),
                "audience", Map.of("stage", "NEW"),
                "couponTemplateId", coupon.getId()));
        assertThat(rejected.path("code").asInt()).isEqualTo(2600);
        assertThat(rejected.path("message").asText()).contains("已用于其它活动");
    }

    @Test
    @DisplayName("时间倒置的活动直接拒绝，不能等发券时才发现")
    void campaignRejectsInvertedDateRange() throws Exception {
        VenueEntity venue = newVenue("CAMP-DATE");
        SysUserEntity manager = account("MANAGER", venue.getId());
        seedAudience(venue, 1);

        JsonNode rejected = call(post("/api/v1/admin/campaigns"), manager, Map.of(
                "name", "时间倒置",
                "startAt", LocalDateTime.now().plusDays(5).toString(),
                "endAt", LocalDateTime.now().minusDays(1).toString(),
                "audience", Map.of("stage", "NEW")));
        assertThat(rejected.path("code").asInt()).isEqualTo(1001);
        assertThat(rejected.path("message").asText()).contains("结束时间必须晚于开始时间");
    }

    @Test
    @DisplayName("跨店越权：别的店长看不到也动不了本店活动")
    void managerOfAnotherVenueCannotTouchTheCampaign() throws Exception {
        VenueEntity mine = newVenue("CAMP-MINE");
        VenueEntity other = newVenue("CAMP-OTHER");
        SysUserEntity mineManager = account("MANAGER", mine.getId());
        SysUserEntity otherManager = account("MANAGER", other.getId());
        seedAudience(mine, 2);
        CouponTemplateEntity coupon = couponTemplate(mine.getId());

        JsonNode created = ok(post("/api/v1/admin/campaigns"), mineManager, Map.of(
                "name", "本店活动",
                "startAt", LocalDateTime.now().toString(),
                "endAt", LocalDateTime.now().plusDays(5).toString(),
                "audience", Map.of("stage", "NEW"),
                "couponTemplateId", coupon.getId()));
        long campaignId = created.path("id").asLong();

        // 列表里看不到
        JsonNode otherList = ok(get("/api/v1/admin/campaigns"), otherManager, null);
        assertThat(otherList.findValuesAsText("name")).doesNotContain("本店活动");

        // 想开始别人的活动 → 权限不足
        assertThat(code(post("/api/v1/admin/campaigns/" + campaignId + "/activate"), otherManager))
                .isEqualTo(1003);
    }

    /* ======================= 助手联动 ======================= */

    @Test
    @DisplayName("AI 助手能按画像回答「谁快流失了」，且只看得见本店会员")
    void assistantAnswersFromThePersonaTableWithinItsOwnVenue() throws Exception {
        VenueEntity mine = newVenue("AGENT-PERSONA");
        VenueEntity other = newVenue("AGENT-OTHER");
        SysUserEntity manager = account("MANAGER", mine.getId());
        seedAudience(mine, 3);
        seedAudience(other, 2);   // 外店的画像不能出现在本店店长的回答里

        JsonNode tool = ok(post("/api/v1/agent/query"), manager,
                Map.of("tool", "personas", "arguments", Map.of("stage", "NEW")));
        JsonNode records = tool.path("data").path("records");

        assertThat(records).hasSize(3);
        List<String> names = new ArrayList<>();
        records.forEach(r -> names.add(r.path("memberName").asText()));
        assertThat(names).containsExactlyInAnyOrder("活动会员0", "活动会员1", "活动会员2");
        assertThat(records.get(0).path("stage").asText()).isEqualTo("新客");
        assertThat(records.get(0).path("churnRisk").isNumber()).isTrue();
    }

    /* ======================= 评审后的口径与权限修正 ======================= */

    @Test
    @DisplayName("净支付要扣掉真正退出去的钱，不能只看订单实付")
    void netPaidSubtractsRefunds() {
        VenueEntity venue = newVenue("PERSONA-REFUND");
        MemberEntity m = newMember(venue, "退款会员", "FAT_LOSS");
        paidOrder(venue, m, "2000.00");

        assertThat(personaService.recompute(m.getId()).getNetPaidCents())
                .as("先确认基准是订单实付").isEqualTo(200000L);

        refundRow(venue, m, 80000L, "PAID");
        assertThat(personaService.recompute(m.getId()).getNetPaidCents())
                .as("已登记支付的退款必须冲减").isEqualTo(120000L);

        // 只是申请/审核通过、钱还没出去的，不该冲减
        refundRow(venue, m, 50000L, "PENDING");
        assertThat(personaService.recompute(m.getId()).getNetPaidCents())
                .as("未支付的退款不影响净支付").isEqualTo(120000L);
    }

    @Test
    @DisplayName("门禁入场也算到店，自己练的会员不该被判成沉默")
    void gateEntryCountsAsVisit() {
        VenueEntity venue = newVenue("PERSONA-GATE");
        MemberEntity m = newMember(venue, "自主训练会员", "FAT_LOSS");

        var gate = new com.gym.fitness.module.commercial.entity.AccessGrantEntity();
        gate.setMemberId(m.getId());
        gate.setVenueId(venue.getId());
        gate.setToken("tok-" + UUID.randomUUID());
        gate.setIssuedAt(LocalDateTime.now().minusDays(2));
        gate.setExpiresAt(LocalDateTime.now().minusDays(2).plusSeconds(60));
        gate.setUsedAt(LocalDateTime.now().minusDays(2));
        gate.setUsedVenueId(venue.getId());
        accessGrants.saveAndFlush(gate);

        var p = personaService.recompute(m.getId());
        assertThat(p.getVisitCount30d()).as("门禁入场要计入近 30 天到店").isGreaterThanOrEqualTo(1);
        assertThat(p.getDaysSinceLastVisit()).as("最近一次到店应取自门禁").isLessThanOrEqualTo(2);
    }

    @Test
    @DisplayName("剩余价值取价值账余额，不是当初的订单实付")
    void remainingValueComesFromValueAccount() {
        VenueEntity venue = newVenue("PERSONA-VALUE");
        MemberEntity m = newMember(venue, "价值账会员", "FAT_LOSS");
        var order = paidOrder(venue, m, "1000.00");
        var product = product(venue, "价值账课程包");
        var ent = entitlement(venue, m, product.getId(), order.getId());

        // 还没上过课、也没有价值账户：退回订单实付（历史数据的折中）
        assertThat(personaService.recompute(m.getId()).getRemainingValueCents())
                .as("没有价值账户时退回订单实付").isEqualTo(100000L);

        var account = new com.gym.fitness.module.finance.entity.EntitlementValueAccountEntity();
        account.setEntitlementId(ent.getId());
        account.setMemberId(m.getId());
        account.setVenueId(venue.getId());
        account.setBalanceCents(30000L);
        valueAccounts.saveAndFlush(account);

        assertThat(personaService.recompute(m.getId()).getRemainingValueCents())
                .as("有价值账户时以余额为准（已上过的课要扣掉）").isEqualTo(30000L);
    }

    @Test
    @DisplayName("按编号读画像也要守门店范围，不能越权看他店会员")
    void personaDetailIsScopedToVenue() throws Exception {
        VenueEntity mine = newVenue("PERSONA-SCOPE-A");
        VenueEntity other = newVenue("PERSONA-SCOPE-B");
        SysUserEntity manager = account("MANAGER", mine.getId());
        MemberEntity victim = newMember(other, "他店会员", "FAT_LOSS");

        assertThat(code(get("/api/v1/persona/" + victim.getId()), manager))
                .as("跨店读画像必须被拒").isEqualTo(1003);
        assertThat(code(post("/api/v1/persona/" + victim.getId() + "/refresh"), manager))
                .as("跨店触发重算也要被拒").isEqualTo(1003);
    }

    @Test
    @DisplayName("活动详情要守门店范围，发放要守活动起止时间")
    void campaignDetailScopeAndIssueWindow() throws Exception {
        VenueEntity venue = newVenue("PERSONA-CAMP");
        SysUserEntity manager = account("MANAGER", venue.getId());
        SysUserEntity outsider = account("MANAGER", newVenue("PERSONA-CAMP-OUT").getId());
        seedAudience(venue, 2);
        CouponTemplateEntity coupon = couponTemplate(venue.getId());

        long id = ok(post("/api/v1/admin/campaigns"), manager, Map.of(
                "name", "未来活动",
                "type", "CUSTOM",
                "startAt", LocalDateTime.now().plusDays(2).toString(),
                "endAt", LocalDateTime.now().plusDays(10).toString(),
                "audience", Map.of("stage", "NEW"),
                "couponTemplateId", coupon.getId())).path("id").asLong();

        assertThat(code(get("/api/v1/admin/campaigns/" + id), outsider))
                .as("跨店读活动详情必须被拒").isEqualTo(1003);

        ok(post("/api/v1/admin/campaigns/" + id + "/activate"), manager, Map.of());
        JsonNode issued = call(post("/api/v1/admin/campaigns/" + id + "/issue"), manager, Map.of());
        assertThat(issued.path("code").asInt()).as("活动未开始不该能发券").isNotZero();
        assertThat(issued.path("message").asText()).contains("还没开始");
    }

    private SalesOrderEntity paidOrder(VenueEntity venue, MemberEntity m, String amount) {
        var o = new SalesOrderEntity();
        o.setOrderNo(UUID.randomUUID().toString());
        o.setOrderType("NEW");
        o.setMemberId(m.getId());
        o.setProductId(product(venue, "画像口径商品").getId());
        o.setVenueId(venue.getId());
        o.setOriginalAmount(new BigDecimal(amount));
        o.setPaidAmount(new BigDecimal(amount));
        o.setStatus("PAID");
        o.setPaidAt(LocalDateTime.now().minusDays(10));
        return orders.saveAndFlush(o);
    }

    private void refundRow(VenueEntity venue, MemberEntity m, long amountCents, String status) {
        var r = new com.gym.fitness.module.finance.entity.RefundApplicationEntity();
        r.setRefundNo("RF-" + UUID.randomUUID());
        r.setEntitlementId(1L);
        r.setMemberId(m.getId());
        r.setVenueId(venue.getId());
        r.setAmountCents(amountCents);
        r.setStatus(status);
        r.setReason("测试");
        r.setRequestedBy(1L);
        r.setIdempotencyKey(UUID.randomUUID().toString());
        r.setRequestFingerprint(UUID.randomUUID().toString());
        r.setRequestedAt(LocalDateTime.now().minusDays(3));
        refunds.saveAndFlush(r);
    }

    private com.gym.fitness.module.commercial.entity.MembershipProductEntity product(VenueEntity venue, String name) {
        var p = new com.gym.fitness.module.commercial.entity.MembershipProductEntity();
        p.setName(name);
        p.setCategory("PACKAGE");
        p.setProductType("PRIVATE_PACKAGE");
        p.setValidityDays(90);
        p.setTotalUses(10);
        p.setPrice(new BigDecimal("1000"));
        p.setVenueId(venue.getId());
        p.setStatus("ACTIVE");
        p.setAccessAllowed(false);
        return products.saveAndFlush(p);
    }

    private MemberEntitlementEntity entitlement(VenueEntity venue, MemberEntity m, Long productId, Long orderId) {
        var e = new MemberEntitlementEntity();
        e.setEntitlementNo(UUID.randomUUID().toString());
        e.setMemberId(m.getId());
        e.setProductId(productId);
        e.setSourceOrderId(orderId);
        e.setVenueId(venue.getId());
        e.setValidFrom(LocalDate.now().minusDays(5));
        e.setValidUntil(LocalDate.now().plusDays(60));
        e.setTotalUses(10);
        e.setRemainingUses(10);
        e.setStatus("ACTIVE");
        return entitlements.saveAndFlush(e);
    }

    /* ======================= 辅助 ======================= */

    private JsonNode call(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
                          SysUserEntity user, Object body) throws Exception {
        if (body != null) builder.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        String response = mvc.perform(builder.header("Authorization", "Bearer " + token(user)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(response);
    }

    private JsonNode ok(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
                        SysUserEntity user, Object body) throws Exception {
        JsonNode node = call(builder, user, body);
        // 项目约定：业务失败也是 HTTP 200 + 业务码，所以断言必须看 code
        assertThat(node.path("code").asInt()).as(node.path("message").asText()).isZero();
        return node.path("data");
    }

    private int code(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder builder,
                     SysUserEntity user) throws Exception {
        return call(builder, user, Map.of()).path("code").asInt();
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
        u.setUsername("persona-" + UUID.randomUUID());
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

    private String token(SysUserEntity u) {
        return jwt.generateToken(u.getId(), u.getUsername(), u.getRole().getCode(),
                u.getVenueId(), u.currentSessionVersion());
    }

    private MemberEntity newMember(VenueEntity venue, String name, String goal) {
        MemberEntity m = new MemberEntity();
        m.setMemberNo("T" + UUID.randomUUID().toString().substring(0, 10).toUpperCase());
        m.setRealName(name);
        m.setPhone("135" + String.format("%08d", Math.abs(UUID.randomUUID().hashCode()) % 100000000));
        m.setVenueId(venue.getId());
        m.setTrainingGoal(goal);
        m.setStatus("ACTIVE");
        return members.saveAndFlush(m);
    }

    /** 造一批「新客」画像：无消费、无到店记录 → 稳定落在 NEW 阶段。 */
    private List<MemberEntity> seedAudience(VenueEntity venue, int count) {
        List<MemberEntity> list = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            MemberEntity m = newMember(venue, "活动会员" + i, "FAT_LOSS");
            personaService.recompute(m.getId());
            list.add(m);
        }
        return list;
    }

    private CouponTemplateEntity couponTemplate(Long venueId) {
        CouponTemplateEntity t = new CouponTemplateEntity();
        t.setVenueId(venueId);
        t.setName("活动券-" + UUID.randomUUID().toString().substring(0, 6));
        t.setCouponType("FULL_REDUCTION");
        t.setThresholdCents(10000L);
        t.setDiscountCents(2000L);
        t.setDiscountRate(BigDecimal.ONE);
        t.setTotalQuantity(0);
        t.setIssuedQuantity(0);
        t.setValidFrom(LocalDate.now());
        t.setValidUntil(LocalDate.now().plusDays(90));
        t.setStatus("ACTIVE");
        return templates.saveAndFlush(t);
    }
}
