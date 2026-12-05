package com.gym.fitness.module.persona.repository;

import com.gym.fitness.module.booking.entity.BookingEntity;
import com.gym.fitness.module.commercial.entity.MemberEntitlementEntity;
import com.gym.fitness.module.commercial.entity.SalesOrderEntity;
import com.gym.fitness.module.member.entity.BodyMeasurementEntity;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Repository;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 画像数据采集：只读查询各业务模块的原始记录，不修改任何业务数据。
 * 用 EntityManager 直查，避免依赖其它模块 Repository 的既有方法签名。
 */
@Repository
public class PersonaSourceRepository {

    @PersistenceContext
    private EntityManager em;

    public List<SalesOrderEntity> orders(Long memberId) {
        return em.createQuery("select o from SalesOrderEntity o where o.memberId = :m order by o.paidAt desc",
                        SalesOrderEntity.class)
                .setParameter("m", memberId).getResultList();
    }

    public List<MemberEntitlementEntity> entitlements(Long memberId) {
        return em.createQuery("select e from MemberEntitlementEntity e where e.memberId = :m",
                        MemberEntitlementEntity.class)
                .setParameter("m", memberId).getResultList();
    }

    public List<BookingEntity> bookings(Long memberId) {
        return em.createQuery("select b from BookingEntity b where b.memberId = :m", BookingEntity.class)
                .setParameter("m", memberId).getResultList();
    }

    public List<BodyMeasurementEntity> measurements(Long memberId) {
        return em.createQuery("select m from BodyMeasurementEntity m where m.memberId = :mid order by m.measuredOn desc",
                        BodyMeasurementEntity.class)
                .setParameter("mid", memberId).getResultList();
    }

    /** 该会员最近一次签到时间（用于"距上次到店"）。 */
    public LocalDateTime lastCheckIn(Long memberId) {
        List<LocalDateTime> list = em.createQuery(
                        "select max(b.checkedInAt) from BookingEntity b where b.memberId = :m", LocalDateTime.class)
                .setParameter("m", memberId).getResultList();
        return list.isEmpty() ? null : list.get(0);
    }

    /**
     * 真正入场的门禁记录。
     *
     * <p>只认 {@code direction='IN' AND result='APPROVED'}：离场扫码也会消费令牌，
     * 但不算到店；历史记录里没有方向信息时宁可不计入，也不默认成入场。</p>
     */
    public List<LocalDateTime> accessEntryTimes(Long memberId) {
        return em.createQuery("select a.scannedAt from AccessRecordEntity a"
                        + " where a.memberId = :m and a.direction = 'IN' and a.result = 'APPROVED'"
                        + " order by a.scannedAt desc", LocalDateTime.class)
                .setParameter("m", memberId).getResultList();
    }
}
