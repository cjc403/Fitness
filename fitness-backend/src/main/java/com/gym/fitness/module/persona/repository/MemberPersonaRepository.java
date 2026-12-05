package com.gym.fitness.module.persona.repository;

import com.gym.fitness.module.persona.entity.MemberPersonaEntity;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface MemberPersonaRepository extends JpaRepository<MemberPersonaEntity, Long> {

    Optional<MemberPersonaEntity> findByMemberId(Long memberId);

    List<MemberPersonaEntity> findByMemberIdIn(Collection<Long> memberIds);

    long countByVenueId(Long venueId);

    long countByStage(String stage);

    /** 人群筛选：门店必填，其余条件可选。活动的人群选择也走这里。 */
    @Query("select p from MemberPersonaEntity p where (:venueId is null or p.venueId = :venueId)"
            + " and (:stage is null or p.stage = :stage)"
            + " and (:minScore is null or p.compositeScore >= :minScore)"
            + " and (:minRisk is null or p.churnRisk >= :minRisk)"
            + " and (:inactiveDays is null or p.daysSinceLastVisit >= :inactiveDays)"
            + " and (:tagCode is null or exists (select 1 from MemberPersonaTagEntity t"
            + "     where t.memberId = p.memberId and t.tagCode = :tagCode))")
    Page<MemberPersonaEntity> search(@Param("venueId") Long venueId,
                                     @Param("stage") String stage,
                                     @Param("minScore") Integer minScore,
                                     @Param("minRisk") Integer minRisk,
                                     @Param("inactiveDays") Integer inactiveDays,
                                     @Param("tagCode") String tagCode,
                                     Pageable pageable);

    @Query("select p.stage, count(p) from MemberPersonaEntity p where (:venueId is null or p.venueId = :venueId) group by p.stage")
    List<Object[]> countGroupByStage(@Param("venueId") Long venueId);

    /** 概览统计走聚合，不要为了算数字把整表实体拉进内存。 */
    @Query("select count(p) from MemberPersonaEntity p where (:venueId is null or p.venueId = :venueId)")
    long countScoped(@Param("venueId") Long venueId);

    @Query("select count(p) from MemberPersonaEntity p where (:venueId is null or p.venueId = :venueId)"
            + " and p.churnRisk >= :risk")
    long countAtRisk(@Param("venueId") Long venueId, @Param("risk") int risk);

    /** 「高价值沉默」：价值分高但 30 天以上没到店，最值得回访的一群人。 */
    @Query("select count(p) from MemberPersonaEntity p where (:venueId is null or p.venueId = :venueId)"
            + " and p.valueScore >= :score and p.daysSinceLastVisit > :days")
    long countSilent(@Param("venueId") Long venueId, @Param("score") int score, @Param("days") int days);

    @Query("select avg(p.compositeScore) from MemberPersonaEntity p where (:venueId is null or p.venueId = :venueId)")
    Double averageComposite(@Param("venueId") Long venueId);

    @Query("select p.memberId from MemberPersonaEntity p where (:venueId is null or p.venueId = :venueId)")
    List<Long> findMemberIds(@Param("venueId") Long venueId);

    @Query("select p from MemberPersonaEntity p where p.venueId = :venueId order by p.compositeScore desc")
    List<MemberPersonaEntity> findTopByVenue(@Param("venueId") Long venueId, Pageable pageable);

    /**
     * 需要重算的画像：被业务标脏、算法版本变化、超过 24 小时或已跨日。
     *
     * <p>用统一条件保证详情、列表、圈人和助手看到的是同一套新鲜度规则。</p>
     */
    @Query("select p from MemberPersonaEntity p"
            + " where (:venueId is null or p.venueId = :venueId)"
            + " and (coalesce(p.stale, true) = true or p.algorithmVersion <> :algorithmVersion"
            + "      or p.computedAt < :cutoff or p.computedAt < :todayStart)"
            + " order by p.computedAt asc")
    List<MemberPersonaEntity> findStale(@Param("venueId") Long venueId,
                                        @Param("algorithmVersion") String algorithmVersion,
                                        @Param("cutoff") java.time.LocalDateTime cutoff,
                                        @Param("todayStart") java.time.LocalDateTime todayStart,
                                        Pageable pageable);

    @Query("select count(p) from MemberPersonaEntity p"
            + " where (:venueId is null or p.venueId = :venueId)"
            + " and (coalesce(p.stale, true) = true or p.algorithmVersion <> :algorithmVersion"
            + "      or p.computedAt < :cutoff or p.computedAt < :todayStart)")
    long countStale(@Param("venueId") Long venueId,
                    @Param("algorithmVersion") String algorithmVersion,
                    @Param("cutoff") java.time.LocalDateTime cutoff,
                    @Param("todayStart") java.time.LocalDateTime todayStart);
}
