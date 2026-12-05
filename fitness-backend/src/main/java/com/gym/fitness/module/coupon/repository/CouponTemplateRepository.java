package com.gym.fitness.module.coupon.repository;

import com.gym.fitness.module.coupon.entity.CouponTemplateEntity;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface CouponTemplateRepository extends JpaRepository<CouponTemplateEntity, Long> {
    List<CouponTemplateEntity> findAllByOrderByIdDesc();
    List<CouponTemplateEntity> findByVenueIdOrderByIdDesc(Long venueId);

    /**
     * 发放时加模板行锁读取。
     *
     * <p>库存校验、写券、回写 issued_quantity 必须处在同一把锁下，否则两个并发请求
     * 都能读到旧库存，出现“总量 1 却发出 2 张、计数仍是 1”。普通发券与活动发券
     * 都走 {@code CouponService.issue}，因此共用这一把锁。</p>
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select t from CouponTemplateEntity t where t.id = :id")
    Optional<CouponTemplateEntity> findByIdForUpdate(@Param("id") Long id);
}
