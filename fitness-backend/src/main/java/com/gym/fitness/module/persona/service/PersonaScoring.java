package com.gym.fitness.module.persona.service;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 会员画像评分：**纯规则、确定、可解释**。
 *
 * <p>刻意不使用大模型：店长看到"高风险 82 分"一定会问凭什么，答案必须是可复算的规则。
 * 每个维度都返回 reasons（人类可读的依据），供前端展开展示。</p>
 */
public final class PersonaScoring {

    private PersonaScoring() {
    }

    /** 权重：价值 30 / 活跃 25 / 粘性 20 / 履约 15 / 风险 10。 */
    public static final int W_VALUE = 30;
    public static final int W_ACTIVE = 25;
    public static final int W_STICKY = 20;
    public static final int W_FULFILL = 15;
    public static final int W_RISK = 10;

    public enum Stage {
        CHURNED("已流失"), AT_RISK("流失预警"), DECLINING("衰退期"),
        STABLE("稳定期"), GROWING("成长期"), NEW("新客"), PROSPECT("潜客");

        public final String label;

        Stage(String label) {
            this.label = label;
        }
    }

    public record Tag(String code, String type, String label) {
    }

    /** 采集到的原始指标。 */
    public record Inputs(long netPaidCents,
                         int orderCount,
                         int visitCount30d,
                         int visitCount90d,
                         Integer daysSinceLastVisit,
                         int attended,
                         int cancelled,
                         int noShow,
                         int tenureDays,
                         int activeEntitlements,
                         long remainingValueCents,
                         Integer daysToNearestExpiry,
                         int churnRiskFromAnalytics,
                         String trainingGoal,
                         String preferredCourseType,
                         int measureCount,
                         Double weightDeltaKg,
                         Double fatDeltaPct) {
    }

    public record Result(int valueScore,
                         int activeScore,
                         int stickyScore,
                         int fulfillmentScore,
                         int churnRisk,
                         int compositeScore,
                         String stage,
                         String stageLabel,
                         List<Tag> tags,
                         Map<String, List<String>> reasons,
                         List<String> suggestions) {
    }

    private static int clamp(int v) {
        return Math.max(0, Math.min(100, v));
    }

    /** 价值：按净支付（已付 − 退款）分档，叠加购买频次。 */
    private static int valueScore(Inputs in, List<String> why) {
        long yuan = Math.max(0, in.netPaidCents()) / 100;
        int base;
        if (yuan >= 10000) base = 100;
        else if (yuan >= 5000) base = 85;
        else if (yuan >= 2000) base = 65;
        else if (yuan >= 500) base = 40;
        else base = yuan > 0 ? 20 : 0;
        int bonus = Math.min(10, Math.max(0, in.orderCount()) * 2);
        why.add("净支付 ¥" + yuan + "（含退款冲减）→ 基础 " + base + " 分");
        if (bonus > 0) why.add("下单 " + in.orderCount() + " 次 → 加 " + bonus + " 分");
        return clamp(base + bonus);
    }

    /** 活跃：近 30 天到店天数（上课 ∪ 门禁）+ 最近到店新鲜度。 */
    private static int activeScore(Inputs in, List<String> why) {
        int v30 = in.visitCount30d();
        int base;
        if (v30 >= 10) base = 90;
        else if (v30 >= 6) base = 75;
        else if (v30 >= 3) base = 55;
        else if (v30 >= 1) base = 30;
        else base = 0;
        why.add("近 30 天到店 " + v30 + " 天（上课签到与门禁入场按天去重）→ " + base + " 分");
        Integer d = in.daysSinceLastVisit();
        int adj = 0;
        if (d == null) {
            adj = -10;
            why.add("从未到店 → 扣 10 分");
        } else if (d <= 7) {
            adj = 10;
            why.add("最近 7 天内到过店 → 加 10 分");
        } else if (d <= 14) {
            adj = 5;
            why.add("最近 14 天内到过店 → 加 5 分");
        } else if (d > 30) {
            adj = -10;
            why.add("已 " + d + " 天未到店 → 扣 10 分");
        }
        return clamp(base + adj);
    }

    /** 粘性：在训时长 + 有效权益 + 剩余价值。 */
    private static int stickyScore(Inputs in, List<String> why) {
        int tenure = in.tenureDays();
        int base;
        if (tenure > 365) base = 90;
        else if (tenure > 180) base = 75;
        else if (tenure > 90) base = 55;
        else if (tenure > 30) base = 35;
        else base = 15;
        why.add("在训 " + tenure + " 天 → " + base + " 分");
        int ent = Math.min(10, in.activeEntitlements() * 3);
        if (ent > 0) why.add("有效权益 " + in.activeEntitlements() + " 项 → 加 " + ent + " 分");
        int rem = in.remainingValueCents() > 0 ? 5 : 0;
        if (rem > 0) why.add("仍有剩余价值 → 加 5 分");
        return clamp(base + ent + rem);
    }

    /** 履约：出勤率减去爽约惩罚。 */
    private static int fulfillmentScore(Inputs in, List<String> why) {
        int total = in.attended() + in.cancelled() + in.noShow();
        if (total == 0) {
            why.add("暂无可统计的预约记录 → 记 60 分（中性）");
            return 60;
        }
        int rate = (int) Math.round(in.attended() * 100.0 / total);
        int penalty = Math.min(20, in.noShow() * 8);
        why.add("签到 " + in.attended() + " / 共 " + total + " 条预约 → 出勤率 " + rate + "%");
        if (penalty > 0) why.add("爽约 " + in.noShow() + " 次 → 扣 " + penalty + " 分");
        return clamp(rate - penalty);
    }

    /** 风险：沿用经营分析的风险分，再叠加到期与长期沉默。 */
    private static int churnRisk(Inputs in, List<String> why) {
        int base = clamp(in.churnRiskFromAnalytics());
        why.add("经营分析流失风险 " + base + " 分");
        int adj = 0;
        Integer exp = in.daysToNearestExpiry();
        if (exp != null && exp <= 7) {
            adj += 8;
            why.add("权益 " + exp + " 天内到期 → 加 8 分风险");
        } else if (exp != null && exp <= 30) {
            adj += 4;
            why.add("权益 30 天内到期 → 加 4 分风险");
        }
        Integer d = in.daysSinceLastVisit();
        if (d != null && d > 45) {
            adj += 10;
            why.add("超过 45 天未到店 → 加 10 分风险");
        }
        return clamp(base + adj);
    }

    private static Stage stage(Inputs in, int risk, int active) {
        Integer d = in.daysSinceLastVisit();
        boolean noEntitlement = in.activeEntitlements() == 0;
        if (d != null && d > 90 && noEntitlement) return Stage.CHURNED;
        if (risk >= 70 || (d != null && d > 45)) return Stage.AT_RISK;
        if (d != null && d > 30) return Stage.DECLINING;
        if (in.tenureDays() >= 180 && in.visitCount30d() >= 4) return Stage.STABLE;
        if (in.tenureDays() >= 30 && in.visitCount30d() >= 2) return Stage.GROWING;
        if (in.tenureDays() < 30) return Stage.NEW;
        if (active == 0) return Stage.DECLINING;
        return Stage.GROWING;
    }

    private static List<Tag> tags(Inputs in, Stage stage, int risk, int valueScore) {
        List<Tag> tags = new ArrayList<>();
        if (valueScore >= 85) {
            tags.add(new Tag("HIGH_VALUE", "VALUE", "高价值"));
        }
        if (valueScore >= 85 && in.daysSinceLastVisit() != null && in.daysSinceLastVisit() > 30) {
            tags.add(new Tag("HIGH_VALUE_SILENT", "RISK", "高价值沉默"));
        }
        if (in.daysToNearestExpiry() != null && in.daysToNearestExpiry() <= 30) {
            tags.add(new Tag("EXPIRING", "RISK", "权益将到期"));
        }
        int total = in.attended() + in.cancelled() + in.noShow();
        if (total >= 5 && in.noShow() * 100.0 / total >= 20) {
            tags.add(new Tag("NO_SHOW_RISK", "RISK", "爽约偏高"));
        }
        if (stage == Stage.NEW) {
            tags.add(new Tag("NEW_MEMBER", "VALUE", "新客"));
        }
        if ("减脂".equals(in.trainingGoal()) || "减脂塑形".equals(in.trainingGoal())) {
            tags.add(new Tag("GOAL_FAT_LOSS", "BODY", "减脂中"));
        } else if ("增肌".equals(in.trainingGoal()) || "增肌训练".equals(in.trainingGoal())) {
            tags.add(new Tag("GOAL_MUSCLE", "BODY", "增肌中"));
        } else if ("体能".equals(in.trainingGoal()) || "综合训练".equals(in.trainingGoal())) {
            tags.add(new Tag("GOAL_ENDURANCE", "BODY", "体能提升"));
        }
        if (in.measureCount() >= 3 && in.weightDeltaKg() != null && Math.abs(in.weightDeltaKg()) < 0.5) {
            tags.add(new Tag("BODY_STALLED", "BODY", "体测停滞"));
        }
        if (in.visitCount30d() >= 8) {
            tags.add(new Tag("HIGH_FREQUENCY", "BEHAVIOR", "高频到店"));
        }
        String type = in.preferredCourseType();
        if ("PRIVATE".equals(type)) {
            tags.add(new Tag("PREFER_PRIVATE", "PREFERENCE", "私教偏好"));
        } else if ("GROUP".equals(type)) {
            tags.add(new Tag("PREFER_GROUP", "PREFERENCE", "团课偏好"));
        }
        return tags;
    }

    private static List<String> suggestions(Stage stage, int risk, List<Tag> tags) {
        List<String> out = new ArrayList<>();
        for (Tag t : tags) {
            switch (t.code()) {
                case "HIGH_VALUE_SILENT" -> out.add("顾问 1 对 1 回访，并发放专属唤醒券");
                case "EXPIRING" -> out.add("提前联系续费，给出到期前续费优惠");
                case "NO_SHOW_RISK" -> out.add("确认上课时间是否合适，必要时改约固定时段");
                case "NEW_MEMBER" -> out.add("7 天内未到店则邀约首课，建立训练习惯");
                case "BODY_STALLED" -> out.add("教练复核训练与饮食计划，调整强度");
                default -> {
                }
            }
        }
        if (out.isEmpty()) {
            switch (stage) {
                case AT_RISK -> out.add("列入流失预警名单，安排回访");
                case DECLINING -> out.add("查看近期课程偏好，推送一次小额体验");
                case STABLE -> out.add("维持关系，邀请参加会员活动");
                default -> out.add("保持常规跟进即可");
            }
        }
        if (risk >= 70) {
            out.add("高风险：优先安排人工回访，不建议只发消息");
        }
        return out;
    }

    public static Result score(Inputs in) {
        Map<String, List<String>> reasons = new LinkedHashMap<>();
        List<String> vWhy = new ArrayList<>();
        List<String> aWhy = new ArrayList<>();
        List<String> sWhy = new ArrayList<>();
        List<String> hWhy = new ArrayList<>();
        List<String> rWhy = new ArrayList<>();

        int v = valueScore(in, vWhy);
        int a = activeScore(in, aWhy);
        int s = stickyScore(in, sWhy);
        int h = fulfillmentScore(in, hWhy);
        int r = churnRisk(in, rWhy);

        reasons.put("VALUE", vWhy);
        reasons.put("ACTIVE", aWhy);
        reasons.put("STICKY", sWhy);
        reasons.put("FULFILLMENT", hWhy);
        reasons.put("RISK", rWhy);

        Stage st = stage(in, r, a);
        List<Tag> tags = tags(in, st, r, v);

        int composite = clamp((W_VALUE * v + W_ACTIVE * a + W_STICKY * s
                + W_FULFILL * h + W_RISK * (100 - r)) / 100);

        return new Result(v, a, s, h, r, composite, st.name(), st.label, tags, reasons,
                suggestions(st, r, tags));
    }
}
