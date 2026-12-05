package com.gym.fitness.module.campaign.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gym.fitness.common.exception.BusinessException;
import com.gym.fitness.module.campaign.dto.CampaignDtos.*;
import com.gym.fitness.module.campaign.entity.CampaignEntity;
import com.gym.fitness.module.campaign.entity.CampaignIssueEntity;
import com.gym.fitness.module.campaign.repository.CampaignIssueRepository;
import com.gym.fitness.module.campaign.repository.CampaignRepository;
import com.gym.fitness.module.coupon.dto.CouponDtos.IssueRequest;
import com.gym.fitness.module.coupon.entity.MemberCouponEntity;
import com.gym.fitness.module.coupon.repository.MemberCouponRepository;
import com.gym.fitness.module.coupon.service.CouponService;
import com.gym.fitness.module.member.entity.MemberEntity;
import com.gym.fitness.module.member.repository.MemberRepository;
import com.gym.fitness.module.persona.dto.PersonaDtos.PersonaCard;
import com.gym.fitness.module.persona.service.PersonaService;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.util.*;

/**
 * 营销活动：用画像选人 → 复用券发放 → 用真实核销复盘。
 * 金额与核销完全走既有 coupon 体系，这里不产生任何新的资金计算。
 */
@Service
@RequiredArgsConstructor
public class CampaignService {

    private static final int MAX_AUDIENCE = 500;

    private final CampaignRepository campaigns;
    private final CampaignIssueRepository issues;
    private final MemberRepository memberRepository;
    private final MemberCouponRepository memberCoupons;
    private final PersonaService personaService;
    private final CouponService couponService;
    private final ObjectMapper json;

    public static String typeLabel(String type) {
        return switch (type == null ? "" : type) {
            case "HOLIDAY" -> "节假日";
            case "ANNIVERSARY" -> "周年庆";
            case "REFERRAL" -> "转介绍";
            case "CLEARANCE" -> "清库存";
            default -> "自定义";
        };
    }

    public static String statusLabel(String status) {
        return switch (status == null ? "" : status) {
            case CampaignEntity.STATUS_DRAFT -> "草稿";
            case CampaignEntity.STATUS_ACTIVE -> "进行中";
            case CampaignEntity.STATUS_ENDED -> "已结束";
            case CampaignEntity.STATUS_CANCELLED -> "已取消";
            default -> status;
        };
    }

    /** 人群预览：发券前必须调用，返回人数 + 前 20 人样例 + 命中说明。 */
    @Transactional
    public AudiencePreview preview(Long venueId, AudienceRule rule) {
        // 圈人前先按统一规则刷新过期画像，避免用旧阶段/旧标签选中错误人群。
        personaService.refreshStale(venueId, MAX_AUDIENCE);
        personaService.requireFreshAudience(venueId);
        var pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "compositeScore"));
        Page<PersonaCard> page = personaService.searchSnapshot(venueId,
                rule == null ? null : rule.stage(),
                rule == null ? null : rule.minScore(),
                rule == null ? null : rule.minRisk(),
                rule == null ? null : rule.inactiveDays(),
                rule == null ? null : rule.tag(),
                pageable);
        List<PreviewMember> sample = page.getContent().stream()
                .map(c -> new PreviewMember(c.memberId(), c.memberName(), c.stage(), c.stageLabel(),
                        c.compositeScore(), c.churnRisk(), c.daysSinceLastVisit(), c.netPaidCents(),
                        c.tags().stream().map(t -> t.label()).toList()))
                .toList();
        String explanation = describe(rule);
        return new AudiencePreview(page.getTotalElements(), sample, explanation);
    }

    private String describe(AudienceRule rule) {
        if (rule == null) return "未设置筛选条件，将覆盖本店全部已建立画像的会员";
        List<String> parts = new ArrayList<>();
        if (rule.stage() != null) parts.add("阶段=" + PersonaService.stageLabel(rule.stage()));
        if (rule.minScore() != null) parts.add("综合分≥" + rule.minScore());
        if (rule.minRisk() != null) parts.add("流失风险≥" + rule.minRisk());
        if (rule.inactiveDays() != null) parts.add("未到店≥" + rule.inactiveDays() + "天");
        if (rule.tag() != null) parts.add("标签=" + PersonaService.label(rule.tag()));
        return parts.isEmpty() ? "未设置筛选条件" : String.join(" 且 ", parts);
    }

    @Transactional(readOnly = true)
    public List<CampaignView> list(Long venueId) {
        List<CampaignEntity> list = venueId == null ? campaigns.findAllByOrderByIdDesc()
                : campaigns.findByVenueIdOrderByIdDesc(venueId);
        List<CampaignView> out = new ArrayList<>();
        for (CampaignEntity c : list) {
            out.add(view(c));
        }
        return out;
    }

    /** 门店范围非空时校验归属，避免按编号读到他店活动。 */
    @Transactional(readOnly = true)
    public CampaignView detail(Long id, Long venueId) {
        return view(require(id, venueId));
    }

    private CampaignView view(CampaignEntity c) {
        long issued = issues.countByCampaignId(c.getId());
        long unattributed = issues.countByCampaignIdAndMemberCouponIdIsNull(c.getId());
        Review review = reviewOf(c);
        return new CampaignView(c.getId(), c.getName(), c.getType(), typeLabel(c.getType()),
                c.getStatus(), statusLabel(c.getStatus()), c.getStartAt(), c.getEndAt(),
                parseRule(c.getAudienceRule()), c.getCouponTemplateId(), c.getAudienceCount(),
                c.getAudienceFingerprint(), issued, review.used(), unattributed, review.revenueCents(),
                c.getVersion() == null ? 0L : c.getVersion(), c.getCreatedAt());
    }

    private record Review(long used, long revenueCents) {
    }

    /**
     * 复盘：只统计本活动实际绑定并核销的券。
     *
     * <p>净收 = 用券订单实付 - 该订单已登记支付的退款。按订单去重后各扣一次，
     * 不把退款申请（PENDING/APPROVED）当已出账，也不重复扣减。</p>
     */
    private Review reviewOf(CampaignEntity c) {
        long used = issues.countUsed(c.getId());
        List<Object[]> rows = issues.usedOrderAmounts(c.getId());
        if (rows.isEmpty()) return new Review(used, 0);
        Map<Long, Long> paidByOrder = new LinkedHashMap<>();
        for (Object[] row : rows) {
            Long orderId = (Long) row[0];
            BigDecimal paid = (BigDecimal) row[1];
            if (orderId == null || paid == null) continue;
            long cents = paid.setScale(2, RoundingMode.HALF_UP).movePointRight(2).longValue();
            // 同一订单被多张券关联时也只统计一次，避免重复放大营收。
            paidByOrder.putIfAbsent(orderId, cents);
        }
        if (paidByOrder.isEmpty()) return new Review(used, 0);

        Map<Long, Long> refundedByOrder = new HashMap<>();
        for (Object[] row : issues.completedRefundsByOrder(paidByOrder.keySet())) {
            refundedByOrder.put((Long) row[0], ((Number) row[1]).longValue());
        }
        long net = 0L;
        for (Map.Entry<Long, Long> entry : paidByOrder.entrySet()) {
            net += entry.getValue() - refundedByOrder.getOrDefault(entry.getKey(), 0L);
        }
        return new Review(used, net);
    }

    @Transactional
    public CampaignView create(Long venueId, Long operatorId, CampaignRequest request) {
        validate(request);
        if (request.couponTemplateId() != null && campaigns.existsByCouponTemplateId(request.couponTemplateId())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "该优惠券已用于其它活动，请为活动单独创建券模板");
        }
        Audience audience = resolveAudience(venueId, request.audience());

        CampaignEntity c = new CampaignEntity();
        c.setVenueId(venueId);
        c.setName(request.name().trim());
        c.setType(request.type() == null ? "CUSTOM" : request.type());
        c.setStartAt(request.startAt());
        c.setEndAt(request.endAt());
        c.setStatus(CampaignEntity.STATUS_DRAFT);
        c.setAudienceRule(writeRule(request.audience()));
        c.setCouponTemplateId(request.couponTemplateId());
        c.setAudienceCount(audience.ids().size());
        c.setAudienceSnapshot(audience.snapshotJson());
        c.setAudienceFingerprint(audience.fingerprint());
        c.setCreatedBy(operatorId);
        return view(campaigns.save(c));
    }

    /**
     * 编辑草稿：只允许 DRAFT；带上 version 做乐观锁，避免两个页面互相覆盖。
     * 已开始的活动不能借编辑绕过“名单确认”这一步。
     */
    @Transactional
    public CampaignView update(Long id, Long venueId, CampaignRequest request) {
        CampaignEntity c = require(id, venueId);
        if (!CampaignEntity.STATUS_DRAFT.equals(c.getStatus())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "只有草稿状态的活动可以编辑；已开始的活动请先结束，再新建活动");
        }
        if (request.version() != null && !request.version().equals(c.getVersion())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "活动已被其他人修改，请刷新后重试");
        }
        validate(request);
        if (request.couponTemplateId() != null
                && campaigns.existsByCouponTemplateIdAndIdNot(request.couponTemplateId(), id)) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "该优惠券已用于其它活动，请为活动单独创建券模板");
        }
        Audience audience = resolveAudience(venueId, request.audience());
        c.setName(request.name().trim());
        c.setType(request.type() == null ? "CUSTOM" : request.type());
        c.setStartAt(request.startAt());
        c.setEndAt(request.endAt());
        c.setAudienceRule(writeRule(request.audience()));
        c.setCouponTemplateId(request.couponTemplateId());
        c.setAudienceCount(audience.ids().size());
        c.setAudienceSnapshot(audience.snapshotJson());
        c.setAudienceFingerprint(audience.fingerprint());
        return view(campaigns.save(c));
    }

    /** 开始活动：重新统计人群（防止草稿期间人群变化）并要求绑定券模板。 */
    @Transactional
    public CampaignView activate(Long id, Long venueId) {
        CampaignEntity c = require(id, venueId);
        if (!CampaignEntity.STATUS_DRAFT.equals(c.getStatus())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED, "只有草稿状态的活动可以开始");
        }
        if (c.getCouponTemplateId() == null) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED, "请先为该活动绑定优惠券");
        }
        Audience audience = resolveAudience(c.getVenueId(), parseRule(c.getAudienceRule()));
        if (audience.ids().isEmpty()) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED, "当前条件下没有匹配的会员");
        }
        confirmAudience(c, audience);
        c.setStatus(CampaignEntity.STATUS_ACTIVE);
        return view(campaigns.save(c));
    }

    /**
     * 重新确认人群：进行中活动在名单变化后，必须由人工重新确认一次才能发放。
     */
    @Transactional
    public CampaignView reconfirm(Long id, Long venueId) {
        CampaignEntity c = require(id, venueId);
        if (!CampaignEntity.STATUS_ACTIVE.equals(c.getStatus())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "只有进行中的活动可以重新确认人群");
        }
        Audience audience = resolveAudience(c.getVenueId(), parseRule(c.getAudienceRule()));
        if (audience.ids().isEmpty()) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED, "当前条件下没有匹配的会员");
        }
        confirmAudience(c, audience);
        return view(campaigns.save(c));
    }

    /** 发放：名单必须与人工确认的快照完全一致；只发给本活动还没发过的会员。 */
    @Transactional
    public IssueResult issue(Long id, Long venueId) {
        CampaignEntity c = require(id, venueId);
        if (!CampaignEntity.STATUS_ACTIVE.equals(c.getStatus())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED, "只有进行中的活动可以发放");
        }
        if (c.getCouponTemplateId() == null) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED, "请先为该活动绑定优惠券");
        }
        // 活动时间之外不该再发券：券的有效期是另一回事，活动自己也有起止
        LocalDateTime now = LocalDateTime.now();
        if (c.getStartAt() != null && now.isBefore(c.getStartAt())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "活动还没开始（" + c.getStartAt().toString().replace('T', ' ').substring(0, 16) + " 开始），不能发放");
        }
        if (c.getEndAt() != null && now.isAfter(c.getEndAt())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "活动已过结束时间，请先结束活动；避免继续向已失效的活动发券");
        }

        Audience current = resolveAudience(c.getVenueId(), parseRule(c.getAudienceRule()));
        if (current.ids().isEmpty()) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED, "当前条件下没有匹配的会员");
        }
        // 人数相同但换了人也不能静默发放：必须和人工确认的完整名单逐人比对。
        if (c.getAudienceSnapshot() == null || !current.snapshotJson().equals(c.getAudienceSnapshot())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "人群自上次确认后已变化（确认时 " + c.getAudienceCount() + " 人，现在 "
                            + current.ids().size() + " 人），请先点击「重新确认人群」再发放");
        }

        List<Long> pending = new ArrayList<>();
        for (Long memberId : current.ids()) {
            if (!issues.existsByCampaignIdAndMemberId(id, memberId)) pending.add(memberId);
        }
        if (pending.isEmpty()) {
            return new IssueResult(0, current.ids().size(), "该活动的人群都已发放过，未重复发券");
        }
        IssueRequest req = new IssueRequest();
        req.setMemberIds(pending);
        req.setQuantityPerMember(1);
        List<Long> couponIds = couponService.issueDetailed(c.getCouponTemplateId(), req);
        if (couponIds.size() != pending.size()) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "发券结果与名单数量不一致，已回滚本次发放");
        }
        List<CampaignIssueEntity> rows = new ArrayList<>();
        for (int i = 0; i < pending.size(); i++) {
            CampaignIssueEntity row = new CampaignIssueEntity();
            row.setCampaignId(id);
            row.setMemberId(pending.get(i));
            row.setMemberCouponId(couponIds.get(i));
            rows.add(row);
        }
        issues.saveAll(rows);
        return new IssueResult(couponIds.size(), current.ids().size() - pending.size(),
                "已向 " + pending.size() + " 人发放 " + couponIds.size() + " 张券");
    }

    @Transactional
    public CampaignView end(Long id, Long venueId) {
        CampaignEntity c = require(id, venueId);
        if (!CampaignEntity.STATUS_ACTIVE.equals(c.getStatus())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "只有进行中的活动可以结束");
        }
        c.setStatus(CampaignEntity.STATUS_ENDED);
        return view(campaigns.save(c));
    }

    /** 取消草稿：操作失误或不想继续时保留记录，不物理删除。 */
    @Transactional
    public CampaignView cancel(Long id, Long venueId) {
        CampaignEntity c = require(id, venueId);
        if (!CampaignEntity.STATUS_DRAFT.equals(c.getStatus())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "只有草稿状态的活动可以取消；已开始的活动请走结束");
        }
        c.setStatus(CampaignEntity.STATUS_CANCELLED);
        return view(campaigns.save(c));
    }

    /** 发放名单：复盘时店长最想知道"发给了谁、谁真的用了"。 */
    @Transactional(readOnly = true)
    public List<IssueRow> issuedMembers(Long id, Long venueId) {
        CampaignEntity c = require(id, venueId);
        List<CampaignIssueEntity> rows = issues.findByCampaignId(id);
        if (rows.isEmpty()) return List.of();
        List<Long> memberIds = rows.stream().map(CampaignIssueEntity::getMemberId).toList();
        Map<Long, MemberEntity> memberMap = new HashMap<>();
        memberRepository.findAllById(memberIds).forEach(m -> memberMap.put(m.getId(), m));

        List<Long> couponIds = rows.stream().map(CampaignIssueEntity::getMemberCouponId)
                .filter(Objects::nonNull).toList();
        Map<Long, MemberCouponEntity> couponMap = new HashMap<>();
        if (!couponIds.isEmpty()) {
            memberCoupons.findAllById(couponIds).forEach(coupon -> couponMap.put(coupon.getId(), coupon));
        }

        List<IssueRow> out = new ArrayList<>();
        for (CampaignIssueEntity row : rows) {
            MemberEntity m = memberMap.get(row.getMemberId());
            MemberCouponEntity coupon = row.getMemberCouponId() == null ? null : couponMap.get(row.getMemberCouponId());
            String status = coupon == null ? "UNATTRIBUTED" : coupon.getStatus();
            out.add(new IssueRow(row.getMemberId(),
                    m == null ? null : m.getRealName(),
                    m == null ? null : m.getMemberNo(),
                    status, couponStatusLabel(status),
                    row.getIssuedAt(), coupon == null ? null : coupon.getUsedAt()));
        }
        return out;
    }

    public static String couponStatusLabel(String status) {
        return switch (status == null ? "" : status) {
            case "UNUSED" -> "未使用";
            case "USED" -> "已核销";
            case "EXPIRED" -> "已过期";
            case "UNATTRIBUTED" -> "历史未归因";
            default -> "未知";
        };
    }

    private CampaignEntity require(Long id, Long venueId) {
        CampaignEntity c = campaigns.findById(id)
                .orElseThrow(() -> new BusinessException(com.gym.fitness.common.constant.ErrorCode.NOT_FOUND, "活动不存在"));
        if (venueId != null && !venueId.equals(c.getVenueId())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.FORBIDDEN, "不能操作其它门店的活动");
        }
        return c;
    }

    /** 请求校验：金额无关，只校验活动本身的必填与时间顺序。 */
    private void validate(CampaignRequest request) {
        if (request.name() == null || request.name().isBlank()) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.PARAM_ERROR, "活动名称不能为空");
        }
        if (request.startAt() == null || request.endAt() == null || !request.endAt().isAfter(request.startAt())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.PARAM_ERROR, "活动结束时间必须晚于开始时间");
        }
        if (request.name().trim().length() > 40) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.PARAM_ERROR, "活动名称不能超过 40 个字");
        }
    }

    private void confirmAudience(CampaignEntity c, Audience audience) {
        c.setAudienceCount(audience.ids().size());
        c.setAudienceSnapshot(audience.snapshotJson());
        c.setAudienceFingerprint(audience.fingerprint());
    }

    /**
     * 取完整人群并校验上限。
     *
     * <p>必须看查询总数，不能拿第一页长度当全部：人数 501 时第一页只有 500 条，
     * 直接发就会静默漏掉一个人。这里用 501 条的分页去拿总数，超限在写入前拒绝。</p>
     */
    private Audience resolveAudience(Long venueId, AudienceRule rule) {
        // 名单确认与发放都必须基于刷新后的同一份画像。
        personaService.refreshStale(venueId, MAX_AUDIENCE);
        personaService.requireFreshAudience(venueId);
        Page<PersonaCard> page = personaService.searchSnapshot(venueId,
                rule == null ? null : rule.stage(),
                rule == null ? null : rule.minScore(),
                rule == null ? null : rule.minRisk(),
                rule == null ? null : rule.inactiveDays(),
                rule == null ? null : rule.tag(),
                PageRequest.of(0, MAX_AUDIENCE + 1, Sort.by(Sort.Direction.DESC, "compositeScore")));
        long total = page.getTotalElements();
        if (total > MAX_AUDIENCE) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "当前人群 " + total + " 人，超过单活动上限 " + MAX_AUDIENCE + " 人，请缩小范围");
        }
        List<Long> ids = page.getContent().stream().map(PersonaCard::memberId).sorted().toList();
        String snapshot = ids.toString();
        return new Audience(ids, snapshot, sha256(snapshot));
    }

    private record Audience(List<Long> ids, String snapshotJson, String fingerprint) {
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(hash.length * 2);
            for (byte b : hash) out.append(String.format("%02x", b));
            return out.toString();
        } catch (Exception e) {
            throw new IllegalStateException("无法计算人群指纹", e);
        }
    }

    private String writeRule(AudienceRule rule) {
        try {
            return rule == null ? null : json.writeValueAsString(rule);
        } catch (Exception e) {
            return null;
        }
    }

    private AudienceRule parseRule(String raw) {
        if (raw == null || raw.isBlank()) return new AudienceRule(null, null, null, null, null);
        try {
            return json.readValue(raw, AudienceRule.class);
        } catch (Exception e) {
            return new AudienceRule(null, null, null, null, null);
        }
    }
}
