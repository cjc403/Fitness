package com.gym.fitness.config;

import com.gym.fitness.module.persona.service.PersonaService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import javax.sql.DataSource;
import java.sql.Connection;

/**
 * 演示数据一次性修整（F10/F11/F12）。
 *
 * <p><b>默认不运行</b>：只有显式设置 {@code FITCHAIN_DEMO_REPAIR=true}
 * 且启用 {@code demo} profile 时才执行。只处理编码为 {@code DEMO-VENUE} 的门店，
 * 不触碰原门店会员、订单、账号和真实资金记录。</p>
 *
 * <p>处理原则：</p>
 * <ul>
 *   <li>缺失的成功流水/价值账户，按已有演示订单定向补齐并明确标记 {@code DEMO-REPAIR}；</li>
 *   <li>无法按逐笔流水重演的历史交班汇总，只追加“无逐笔来源”标识，不改金额；</li>
 *   <li>入会前的预约/签到取消并保留记录；入会前订单时间按完整链路顺延；</li>
 *   <li>历史排课占位与容量重新对齐；私教容量固定为 1，多余占位取消保留记录；</li>
 *   <li>未来教练/教室重叠的较晚排课取消，重复执行保持幂等。</li>
 * </ul>
 */
@Component
@Profile("demo")
@Order(40)
@RequiredArgsConstructor
public class DemoDataRepairRunner implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(DemoDataRepairRunner.class);
    private static final String DEMO_VENUE_CODE = "DEMO-VENUE";

    @PersistenceContext
    private EntityManager em;

    private final DataSource dataSource;
    private final PersonaService personaService;
    private final DemoEntitlementLedger ledger;

    @Value("${fitness.demo.repair:false}")
    private boolean enabled;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        if (!enabled) {
            log.info("[demo-repair] 未启用（FITCHAIN_DEMO_REPAIR=false），跳过演示数据修整");
            return;
        }
        if (!isPostgres()) {
            log.warn("[demo-repair] 当前数据库不是 PostgreSQL，跳过（该流程只用于日常 PG 演示库）");
            return;
        }
        Long venueId = demoVenueId();
        if (venueId == null) {
            log.info("[demo-repair] 没有编码为 {} 的演示门店，跳过", DEMO_VENUE_CODE);
            return;
        }
        log.info("[demo-repair] 开始修整演示门店 venueId={}", venueId);

        int payments = update(
                "insert into payment_transaction"
                        + " (transaction_no, order_id, transaction_type, amount, payment_method, status,"
                        + "  external_reference, operator_id, occurred_at)"
                        + " select 'DMRP' || o.id, o.id, 'PAYMENT', coalesce(o.paid_amount, 0),"
                        + "        coalesce(o.payment_method, 'WECHAT'), 'SUCCESS', 'DEMO-REPAIR',"
                        + "        o.operator_id, o.paid_at"
                        + " from sales_order o"
                        + " where o.venue_id = ? and o.paid_at is not null"
                        + "   and not exists (select 1 from payment_transaction p where p.order_id = o.id)",
                venueId);
        log.info("[demo-repair] 补齐成功收款流水 {} 条", payments);

        int accounts = update(
                "insert into entitlement_value_account"
                        + " (entitlement_id, member_id, venue_id, verification_status, product_type,"
                        + "  balance_cents, version, reconciled_at, reconciliation_reason)"
                        + " select e.id, e.member_id, e.venue_id, 'VERIFIED',"
                        + "        coalesce(mp.product_type, 'UNKNOWN'),"
                        + "        coalesce(round(o.paid_amount * 100)::bigint, 0), 0, now(),"
                        + "        'DEMO-REPAIR: 补齐演示订单价值账户'"
                        + " from member_entitlement e"
                        + " join sales_order o on o.id = e.source_order_id"
                        + " left join membership_product mp on mp.id = e.product_id"
                        + " where e.venue_id = ?"
                        + "   and not exists (select 1 from entitlement_value_account a where a.entitlement_id = e.id)",
                venueId);
        log.info("[demo-repair] 补齐权益价值账户 {} 项", accounts);

        int markedShifts = update(
                "update cash_shift set note = coalesce(note, '')"
                        + " || '（历史演示汇总，无逐笔来源）[DEMO-LEGACY-SUMMARY]'"
                        + " where venue_id = ? and status = 'APPROVED' and cutoff_payment_id is null"
                        + "   and coalesce(note, '') not like '%DEMO-LEGACY-SUMMARY%'",
                venueId);
        log.info("[demo-repair] 标记无逐笔来源的历史演示班次 {} 个（金额不变）", markedShifts);

        // F12：入会前的预约/签到取消，保留记录并写清原因。
        int earlyBookings = update(
                "update booking b set status = 'CANCELLED', checked_in_at = null,"
                        + "       cancelled_at = greatest(coalesce(b.booked_at, m.created_at), m.created_at),"
                        + "       cancel_reason = '演示数据修复：入会前预约/签到，取消保留记录'"
                        + " from member m"
                        + " where b.member_id = m.id and m.venue_id = ?"
                        + "   and b.status in ('BOOKED', 'ATTENDED', 'NO_SHOW')"
                        + "   and (b.checked_in_at < m.created_at or b.booked_at < m.created_at)",
                venueId);
        log.info("[demo-repair] 取消入会前预约/签到 {} 条（记录保留）", earlyBookings);

        // F12：入会前订单时间顺延到入会之后，并同步流水与权益起始日。
        int earlyOrders = update(
                "update sales_order o set paid_at = m.created_at + interval '1 hour',"
                        + "       created_at = m.created_at + interval '1 hour',"
                        + "       remark = coalesce(o.remark, '') || ' [DEMO-REPAIR: 入会前订单时间顺延]'"
                        + " from member m"
                        + " where o.member_id = m.id and m.venue_id = ?"
                        + "   and o.paid_at is not null and o.paid_at < m.created_at",
                venueId);
        update("update payment_transaction p set occurred_at = o.paid_at"
                        + " from sales_order o join member m on m.id = o.member_id"
                        + " where p.order_id = o.id and m.venue_id = ? and p.occurred_at < m.created_at",
                venueId);
        int earlyEntitlements = update(
                "update member_entitlement e set valid_from = greatest(e.valid_from, m.created_at::date)"
                        + " from member m"
                        + " where e.member_id = m.id and m.venue_id = ?"
                        + "   and e.valid_from < m.created_at::date",
                venueId);
        log.info("[demo-repair] 顺延入会前订单 {} 笔、权益起始日 {} 项", earlyOrders, earlyEntitlements);

        em.flush();
        // Native date/account repairs above must be visible to the domain reconciliation.
        em.clear();
        var financial = ledger.reconcileVenue(venueId);
        log.info("[demo-repair] 完整价值基准：核对 {}、保留已有领域账 {}、缺少依据跳过 {}",
                financial.reconciled(), financial.unchanged(), financial.incomplete());

        // Never invent measurement dates. Keep the entire original PostgreSQL row,
        // then remove only the exact archived version from the live demo trend.
        int archivedMeasures = update(
                "insert into demo_measurement_quarantine"
                        + " (original_measurement_id,venue_id,member_id,original_json,reason)"
                        + " select b.id,b.venue_id,b.member_id,row_to_json(b)::text,"
                        + " 'DEMO-REPAIR: 模拟体测早于入会，原始行保留，退出当前趋势'"
                        + " from body_measurement b join member m on m.id=b.member_id"
                        + " where b.venue_id=? and m.venue_id=? and b.measured_on<m.created_at::date"
                        + " on conflict (original_measurement_id) do nothing", venueId, venueId);
        int quarantinedMeasures = update(
                "delete from body_measurement b using member m,demo_measurement_quarantine q"
                        + " where b.member_id=m.id and b.id=q.original_measurement_id"
                        + " and b.venue_id=? and m.venue_id=? and q.venue_id=?"
                        + " and b.measured_on<m.created_at::date and q.original_json::jsonb=to_jsonb(b)",
                venueId, venueId, venueId);
        log.info("[demo-repair] 无效体测：完整归档 {}、退出趋势 {}（原始值可恢复）", archivedMeasures, quarantinedMeasures);

        // F11：重新计算占位；历史非私教排课容量不足时上调到实际占位。
        recomputeEnrollment(venueId);
        int raised = update(
                "update course_schedule s set max_students = s.enrolled_count"
                        + " where s.venue_id = ? and s.enrolled_count > coalesce(s.max_students, 0)"
                        + "   and s.course_id not in (select id from course where venue_id = ? and type = 'PRIVATE')",
                venueId, venueId);
        int privateCapacity = update(
                "update course_schedule s set max_students = 1"
                        + " where s.venue_id = ? and s.max_students is distinct from 1"
                        + "   and s.course_id in (select id from course where venue_id = ? and type = 'PRIVATE')",
                venueId, venueId);
        int extraPrivate = update(
                "with ranked as ("
                        + "  select b.id, row_number() over (partition by b.schedule_id order by b.id) rn"
                        + "  from booking b join course_schedule s on s.id = b.schedule_id"
                        + "  join course c on c.id = s.course_id"
                        + "  where s.venue_id = ? and c.type = 'PRIVATE'"
                        + "    and b.status in ('BOOKED','ATTENDED','NO_SHOW')"
                        + ") update booking b set status = 'CANCELLED', checked_in_at = null, cancelled_at = now(),"
                        + "       cancel_reason = '演示数据修复：私教容量为 1，取消多余占位'"
                        + " from ranked r where b.id = r.id and r.rn > 1",
                venueId);
        recomputeEnrollment(venueId);
        log.info("[demo-repair] 排课容量修正：上调历史容量 {} 节、私教容量修正 {} 节、取消私教多余占位 {} 条",
                raised, privateCapacity, extraPrivate);

        // F11：未来排课重叠时取消较晚的一节；重复几轮以清除链式重叠。
        int cancelledOverlaps = 0;
        for (int i = 0; i < 3; i++) {
            int changed = update(
                    "with overlap_ids as ("
                            + "  select b.id from course_schedule a join course_schedule b"
                            + "    on a.id < b.id and a.venue_id = b.venue_id"
                            + "    and a.scheduled_start_time < b.scheduled_end_time"
                            + "    and b.scheduled_start_time < a.scheduled_end_time"
                            + "    and (a.coach_id = b.coach_id or a.room_id = b.room_id)"
                            + "  where a.venue_id = ? and a.status = 'SCHEDULED' and b.status = 'SCHEDULED'"
                            + ") update course_schedule s set status = 'CANCELLED'"
                            + " from overlap_ids o where s.id = o.id",
                    venueId);
            cancelledOverlaps += changed;
            if (changed == 0) break;
        }
        log.info("[demo-repair] 取消未来重叠排课 {} 节", cancelledOverlaps);

        // 修整后重算演示店画像，避免继续展示旧阶段/旧标签。
        var rebuilt = personaService.rebuild(venueId);
        log.info("[demo-repair] 演示画像重算：成功 {} 人，跳过 {} 人", rebuilt.processed(), rebuilt.skipped());

        consistency(venueId);
        log.info("[demo-repair] 完成；所有修改仅限 venueId={} 的演示门店", venueId);
    }

    private void recomputeEnrollment(Long venueId) {
        update("update course_schedule s set enrolled_count = coalesce(("
                        + "  select count(*) from booking b where b.schedule_id = s.id"
                        + "    and b.status in ('BOOKED','ATTENDED','NO_SHOW')), 0)"
                        + " where s.venue_id = ?",
                venueId);
    }

    private void consistency(Long venueId) {
        log.info("[demo-repair][核对] 订单缺流水 {}、权益缺价值账户 {}、入会前签到 {}、占位超容量 {}、"
                        + "私教容量非 1 {}、未来重叠 {}",
                count("select count(*) from sales_order o where o.venue_id = ? and not exists"
                        + " (select 1 from payment_transaction p where p.order_id = o.id)", venueId),
                count("select count(*) from member_entitlement e where e.venue_id = ? and not exists"
                        + " (select 1 from entitlement_value_account a where a.entitlement_id = e.id)", venueId),
                count("select count(*) from booking b join member m on m.id = b.member_id"
                        + " where m.venue_id = ? and b.checked_in_at is not null and b.checked_in_at < m.created_at", venueId),
                count("select count(*) from course_schedule s where s.venue_id = ?"
                        + " and s.enrolled_count > coalesce(s.max_students, 0)", venueId),
                count("select count(*) from course_schedule s where s.venue_id = ?"
                        + " and s.max_students is distinct from 1"
                        + " and s.course_id in (select id from course where venue_id = ? and type = 'PRIVATE')",
                        venueId, venueId),
                count("select count(*) from course_schedule a join course_schedule b"
                        + " on a.id < b.id and a.venue_id = b.venue_id"
                        + " and a.scheduled_start_time < b.scheduled_end_time"
                        + " and b.scheduled_start_time < a.scheduled_end_time"
                        + " and (a.coach_id = b.coach_id or a.room_id = b.room_id)"
                        + " where a.venue_id = ? and a.status = 'SCHEDULED' and b.status = 'SCHEDULED'", venueId));
    }

    private Long demoVenueId() {
        var ids = em.createQuery("select v.id from VenueEntity v where v.code = :code", Long.class)
                .setParameter("code", DEMO_VENUE_CODE).setMaxResults(1).getResultList();
        return ids.isEmpty() ? null : ids.get(0);
    }

    private int update(String sql, Object... params) {
        var query = em.createNativeQuery(sql);
        for (int i = 0; i < params.length; i++) query.setParameter(i + 1, params[i]);
        return query.executeUpdate();
    }

    private long count(String sql, Object... params) {
        var query = em.createNativeQuery(sql);
        for (int i = 0; i < params.length; i++) query.setParameter(i + 1, params[i]);
        return ((Number) query.getSingleResult()).longValue();
    }

    private boolean isPostgres() {
        try (Connection connection = dataSource.getConnection()) {
            return connection.getMetaData().getDatabaseProductName().toLowerCase().contains("postgres");
        } catch (Exception e) {
            return false;
        }
    }
}
