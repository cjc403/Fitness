package com.gym.fitness.module.persona;

import com.gym.fitness.module.persona.service.PersonaScoring;
import com.gym.fitness.module.persona.service.PersonaScoring.Inputs;
import com.gym.fitness.module.persona.service.PersonaScoring.Result;
import com.gym.fitness.module.persona.service.PersonaScoring.Tag;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 画像评分的黄金用例。
 *
 * <p>这些数字是「产品承诺」：店长在界面上看到 64 分，点开解释就能一路对到这 18 个输入指标。
 * 任何人改动权重或分档，都必须先让这里的用例变红，再看清楚变化是否合理 —— 不允许悄悄漂移。</p>
 */
class PersonaScoringTest {

    /** 18 个入参的具名构造器，避免用例里出现一长串裸数字。全零基线。 */
    private static final class In {
        private long netPaidCents;
        private int orderCount;
        private int visitCount30d;
        private int visitCount90d;
        private Integer daysSinceLastVisit;
        private int attended;
        private int cancelled;
        private int noShow;
        private int tenureDays;
        private int activeEntitlements;
        private long remainingValueCents;
        private Integer daysToNearestExpiry;
        private int analyticsRisk;
        private String goal;
        private String preferredType;
        private int measures;
        private Double weightDelta;
        private Double fatDelta;

        In netPaid(long v) { this.netPaidCents = v; return this; }
        In orders(int v) { this.orderCount = v; return this; }
        In visits30(int v) { this.visitCount30d = v; return this; }
        In visits90(int v) { this.visitCount90d = v; return this; }
        In daysSinceLastVisit(Integer v) { this.daysSinceLastVisit = v; return this; }
        In attended(int v) { this.attended = v; return this; }
        In cancelled(int v) { this.cancelled = v; return this; }
        In noShow(int v) { this.noShow = v; return this; }
        In tenure(int v) { this.tenureDays = v; return this; }
        In entitlements(int v) { this.activeEntitlements = v; return this; }
        In remainingValue(long v) { this.remainingValueCents = v; return this; }
        In daysToExpiry(Integer v) { this.daysToNearestExpiry = v; return this; }
        In analyticsRisk(int v) { this.analyticsRisk = v; return this; }
        In goal(String v) { this.goal = v; return this; }
        In preferredType(String v) { this.preferredType = v; return this; }
        In measures(int v) { this.measures = v; return this; }
        In weightDelta(double v) { this.weightDelta = v; return this; }
        In fatDelta(double v) { this.fatDelta = v; return this; }

        Inputs build() {
            return new Inputs(netPaidCents, orderCount, visitCount30d, visitCount90d,
                    daysSinceLastVisit, attended, cancelled, noShow, tenureDays,
                    activeEntitlements, remainingValueCents, daysToNearestExpiry,
                    analyticsRisk, goal, preferredType, measures, weightDelta, fatDelta);
        }
    }

    private static In base() {
        return new In();
    }

    @Test
    @DisplayName("高价值沉默客：钱花得多但 60 天没来，必须被识别成「流失预警 + 专属唤醒券」")
    void highValueSilentMember() {
        Result r = PersonaScoring.score(base()
                .netPaid(1_200_000L).orders(5)
                .visits30(0).visits90(8).daysSinceLastVisit(60)
                .attended(20).cancelled(2).noShow(1)
                .tenure(400).entitlements(1).remainingValue(50_000L).daysToExpiry(20)
                .analyticsRisk(60)
                .build());

        assertThat(r.valueScore()).isEqualTo(100);      // ¥12000 封顶 100
        assertThat(r.activeScore()).isZero();           // 30 天 0 次且 60 天未到店
        assertThat(r.stickyScore()).isEqualTo(98);      // 在训 400 天 90 + 权益 3 + 剩余价值 5
        assertThat(r.fulfillmentScore()).isEqualTo(79); // 出勤 87% − 爽约 8
        assertThat(r.churnRisk()).isEqualTo(74);        // 60 + 到期 4 + 沉默 10
        assertThat(r.compositeScore()).isEqualTo(64);
        assertThat(r.stage()).isEqualTo("AT_RISK");
        assertThat(r.stageLabel()).isEqualTo("流失预警");

        assertThat(codes(r)).contains("HIGH_VALUE", "HIGH_VALUE_SILENT", "EXPIRING");
        assertThat(r.suggestions())
                .contains("顾问 1 对 1 回访，并发放专属唤醒券")
                .contains("提前联系续费，给出到期前续费优惠")
                .anyMatch(s -> s.startsWith("高风险"));
    }

    @Test
    @DisplayName("新客：刚买卡 10 天、来了 1 次，判新客且提示 7 天内邀约首课")
    void brandNewMember() {
        Result r = PersonaScoring.score(base()
                .netPaid(19_900L).orders(1)
                .visits30(1).visits90(1).daysSinceLastVisit(3)
                .attended(1)
                .tenure(10).entitlements(1).remainingValue(19_900L).daysToExpiry(360)
                .analyticsRisk(10)
                .build());

        assertThat(r.valueScore()).isEqualTo(22);       // ¥199 → 20 + 下单 1 次 2
        assertThat(r.activeScore()).isEqualTo(40);      // 1 次 → 30 + 7 天内 10
        assertThat(r.stickyScore()).isEqualTo(23);      // 15 + 权益 3 + 剩余价值 5
        assertThat(r.fulfillmentScore()).isEqualTo(100); // 全部签到
        assertThat(r.churnRisk()).isEqualTo(10);
        assertThat(r.compositeScore()).isEqualTo(45);
        assertThat(r.stage()).isEqualTo("NEW");
        assertThat(codes(r)).containsExactly("NEW_MEMBER");
        assertThat(r.suggestions()).contains("7 天内未到店则邀约首课，建立训练习惯");
    }

    @Test
    @DisplayName("已流失：120 天没来且无有效权益，直接判流失，不再占用预警名单")
    void churnedMember() {
        Result r = PersonaScoring.score(base()
                .netPaid(500_000L).orders(3)
                .visits30(0).visits90(0).daysSinceLastVisit(120)
                .attended(30).cancelled(3).noShow(7)
                .tenure(500)
                .analyticsRisk(70)
                .build());

        assertThat(r.stage()).isEqualTo("CHURNED");
        assertThat(r.stageLabel()).isEqualTo("已流失");
        assertThat(r.fulfillmentScore()).isEqualTo(55);  // 75% − 爽约扣满 20
        assertThat(r.churnRisk()).isEqualTo(80);         // 70 + 沉默 10
        assertThat(r.compositeScore()).isEqualTo(55);
        // 爽约占比 17.5% < 20% 阈值，不该打标
        assertThat(codes(r)).doesNotContain("NO_SHOW_RISK");
    }

    @Test
    @DisplayName("空数据会员：任何指标为空都不能算出负分或崩掉，价值/活跃归零")
    void emptyDataNeverProducesNegativeScore() {
        Result r = PersonaScoring.score(base().build());

        assertThat(r.valueScore()).isZero();
        assertThat(r.activeScore()).isZero();            // 从未到店扣 10 但被夹到 0
        assertThat(r.stickyScore()).isEqualTo(15);       // 在训 0 天的兜底分
        assertThat(r.fulfillmentScore()).isEqualTo(60);  // 无记录记中性
        assertThat(r.churnRisk()).isZero();
        assertThat(r.compositeScore()).isEqualTo(22);
        assertThat(r.stage()).isEqualTo("NEW");
        assertThat(r.reasons().get("FULFILLMENT")).anyMatch(s -> s.contains("中性"));
    }

    @Test
    @DisplayName("稳定期老会员：在训 300 天、月内 8 次，同时命中体测停滞与高频到店")
    void stableMemberWithStalledBodyMetrics() {
        Result r = PersonaScoring.score(base()
                .netPaid(300_000L).orders(2)
                .visits30(8).visits90(30).daysSinceLastVisit(2)
                .attended(50).cancelled(2).noShow(1)
                .tenure(300).entitlements(2).remainingValue(120_000L).daysToExpiry(100)
                .analyticsRisk(15)
                .goal("增肌").preferredType("PRIVATE")
                .measures(4).weightDelta(0.2).fatDelta(-0.1)
                .build());

        assertThat(r.stage()).isEqualTo("STABLE");
        assertThat(r.stageLabel()).isEqualTo("稳定期");
        assertThat(r.compositeScore()).isEqualTo(80);
        assertThat(codes(r))
                .contains("GOAL_MUSCLE", "BODY_STALLED", "HIGH_FREQUENCY", "PREFER_PRIVATE")
                .doesNotContain("HIGH_VALUE", "HIGH_VALUE_SILENT", "EXPIRING");
        assertThat(r.suggestions()).contains("教练复核训练与饮食计划，调整强度");
    }

    @Test
    @DisplayName("权重自检：五个维度权重之和必须是 100，改了要一起改共识")
    void weightsStayNormalised() {
        int sum = PersonaScoring.W_VALUE + PersonaScoring.W_ACTIVE + PersonaScoring.W_STICKY
                + PersonaScoring.W_FULFILL + PersonaScoring.W_RISK;
        assertThat(sum).isEqualTo(100);
    }

    @Test
    @DisplayName("评分是纯函数：同样输入必须得到同样输出，重复计算可复现")
    void scoringIsDeterministic() {
        Inputs in = base()
                .netPaid(1_200_000L).orders(5).visits30(0).daysSinceLastVisit(60)
                .attended(20).cancelled(2).noShow(1)
                .tenure(400).entitlements(1).remainingValue(50_000L).daysToExpiry(20)
                .analyticsRisk(60).build();

        Result a = PersonaScoring.score(in);
        Result b = PersonaScoring.score(in);
        assertThat(a).isEqualTo(b);
    }

    private static List<String> codes(Result r) {
        return r.tags().stream().map(Tag::code).toList();
    }
}
