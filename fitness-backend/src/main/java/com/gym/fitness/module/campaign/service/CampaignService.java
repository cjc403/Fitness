package com.gym.fitness.module.campaign.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.gym.fitness.common.exception.BusinessException;
import com.gym.fitness.module.campaign.dto.CampaignDtos.*;
import com.gym.fitness.module.campaign.entity.CampaignEntity;
import com.gym.fitness.module.campaign.entity.CampaignIssueEntity;
import com.gym.fitness.module.campaign.repository.CampaignIssueRepository;
import com.gym.fitness.module.campaign.repository.CampaignRepository;
import com.gym.fitness.module.coupon.dto.CouponDtos.IssueRequest;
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
    @Transactional(readOnly = true)
    public AudiencePreview preview(Long venueId, AudienceRule rule) {
        var pageable = PageRequest.of(0, 20, Sort.by(Sort.Direction.DESC, "compositeScore"));
        Page<PersonaCard> page = personaService.search(venueId,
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
        Review review = reviewOf(c);
        return new CampaignView(c.getId(), c.getName(), c.getType(), typeLabel(c.getType()),
                c.getStatus(), statusLabel(c.getStatus()), c.getStartAt(), c.getEndAt(),
                parseRule(c.getAudienceRule()), c.getCouponTemplateId(), c.getAudienceCount(),
                issued, review.used(), review.revenueCents(), c.getCreatedAt());
    }

    private record Review(long used, long revenueCents) {
    }

    /** 复盘：只统计"用了本活动券"的订单，不做提成归因。 */
    private Review reviewOf(CampaignEntity c) {
        if (c.getCouponTemplateId() == null) return new Review(0, 0);
        List<Long> memberIds = issues.memberIdsOf(c.getId());
        if (memberIds.isEmpty()) return new Review(0, 0);
        long used = issues.countUsed(c.getCouponTemplateId(), memberIds);
        java.math.BigDecimal revenue = issues.revenueOf(c.getCouponTemplateId(), memberIds);
        long cents = revenue == null ? 0
                : revenue.setScale(2, java.math.RoundingMode.HALF_UP).movePointRight(2).longValue();
        return new Review(used, cents);
    }

    @Transactional
    public CampaignView create(Long venueId, Long operatorId, CampaignRequest request) {
        if (request.name() == null || request.name().isBlank()) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.PARAM_ERROR, "活动名称不能为空");
        }
        if (request.startAt() == null || request.endAt() == null || !request.endAt().isAfter(request.startAt())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.PARAM_ERROR, "活动结束时间必须晚于开始时间");
        }
        if (request.couponTemplateId() != null && campaigns.existsByCouponTemplateId(request.couponTemplateId())) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "该优惠券已用于其它活动，请为活动单独创建券模板");
        }
        AudiencePreview preview = preview(venueId, request.audience());
        if (preview.matched() > MAX_AUDIENCE) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "本次人群 " + preview.matched() + " 人，超过单活动上限 " + MAX_AUDIENCE + " 人，请缩小范围");
        }
        CampaignEntity c = new CampaignEntity();
        c.setVenueId(venueId);
        c.setName(request.name().trim());
        c.setType(request.type() == null ? "CUSTOM" : request.type());
        c.setStartAt(request.startAt());
        c.setEndAt(request.endAt());
        c.setStatus(CampaignEntity.STATUS_DRAFT);
        c.setAudienceRule(writeRule(request.audience()));
        c.setCouponTemplateId(request.couponTemplateId());
        c.setAudienceCount((int) preview.matched());
        c.setCreatedBy(operatorId);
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
        AudiencePreview preview = preview(c.getVenueId(), parseRule(c.getAudienceRule()));
        if (preview.matched() == 0) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED, "当前条件下没有匹配的会员");
        }
        if (preview.matched() > MAX_AUDIENCE) {
            throw new BusinessException(com.gym.fitness.common.constant.ErrorCode.OPERATION_NOT_ALLOWED,
                    "当前人群 " + preview.matched() + " 人，超过上限 " + MAX_AUDIENCE + " 人");
        }
        c.setAudienceCount((int) preview.matched());
        c.setStatus(CampaignEntity.STATUS_ACTIVE);
        return view(campaigns.save(c));
    }

    /** 发放：只发给"当前人群里还没发过"的会员；唯一约束保证重复点击安全。 */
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
        // 预览只给前 20 条样例，发放必须自己取全量人群（上限 MAX_AUDIENCE）
        AudienceRule rule = parseRule(c.getAudienceRule());
        var page = personaService.search(c.getVenueId(), rule.stage(), rule.minScore(),
                rule.minRisk(), rule.inactiveDays(), rule.tag(), PageRequest.of(0, MAX_AUDIENCE));
        List<Long> all = page.getContent().stream().map(PersonaCard::memberId).toList();
        List<Long> pending = new ArrayList<>();
        for (Long memberId : all) {
            if (!issues.existsByCampaignIdAndMemberId(id, memberId)) pending.add(memberId);
        }
        if (pending.isEmpty()) {
            return new IssueResult(0, all.size(), "该活动的人群都已发放过，未重复发券");
        }
        IssueRequest req = new IssueRequest();
        req.setMemberIds(pending);
        req.setQuantityPerMember(1);
        int issued = couponService.issue(c.getCouponTemplateId(), req);
        List<CampaignIssueEntity> rows = new ArrayList<>();
        for (Long memberId : pending) {
            CampaignIssueEntity row = new CampaignIssueEntity();
            row.setCampaignId(id);
            row.setMemberId(memberId);
            rows.add(row);
        }
        issues.saveAll(rows);
        String message = "已向 " + pending.size() + " 人发放 " + issued + " 张券";
        // 人群是发放时重新算的：和「开始活动」时确认的人数不一致要说清楚，别让人以为发给了同一批
        int confirmed = c.getAudienceCount() == null ? 0 : c.getAudienceCount();
        if (confirmed > 0 && all.size() != confirmed) {
            message += "（人群已变化：确认时 " + confirmed + " 人，现在 " + all.size() + " 人）";
        }
        return new IssueResult(issued, all.size() - pending.size(), message);
    }

    @Transactional
    public CampaignView end(Long id, Long venueId) {
        CampaignEntity c = require(id, venueId);
        c.setStatus(CampaignEntity.STATUS_ENDED);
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

        Map<Long, String> statusMap = new HashMap<>();
        Map<Long, java.time.LocalDateTime> usedAt = new HashMap<>();
        if (c.getCouponTemplateId() != null) {
            for (Object[] row : issues.couponStates(c.getCouponTemplateId(), memberIds)) {
                Long memberId = (Long) row[0];
                statusMap.put(memberId, (String) row[1]);
                usedAt.put(memberId, (java.time.LocalDateTime) row[2]);
            }
        }

        List<IssueRow> out = new ArrayList<>();
        for (CampaignIssueEntity row : rows) {
            MemberEntity m = memberMap.get(row.getMemberId());
            String status = statusMap.get(row.getMemberId());
            out.add(new IssueRow(row.getMemberId(),
                    m == null ? null : m.getRealName(),
                    m == null ? null : m.getMemberNo(),
                    status, couponStatusLabel(status),
                    row.getIssuedAt(), usedAt.get(row.getMemberId())));
        }
        return out;
    }

    public static String couponStatusLabel(String status) {
        return switch (status == null ? "" : status) {
            case "UNUSED" -> "未使用";
            case "USED" -> "已核销";
            case "EXPIRED" -> "已过期";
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
