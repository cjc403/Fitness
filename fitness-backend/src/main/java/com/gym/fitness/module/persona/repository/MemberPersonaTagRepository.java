package com.gym.fitness.module.persona.repository;

import com.gym.fitness.module.persona.entity.MemberPersonaTagEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface MemberPersonaTagRepository extends JpaRepository<MemberPersonaTagEntity, Long> {

    List<MemberPersonaTagEntity> findByMemberId(Long memberId);

    List<MemberPersonaTagEntity> findByMemberIdIn(Collection<Long> memberIds);

    /**
     * 直接执行 DELETE，而不是"先查出来再逐条删"。
     * 派生删除要等到 flush 才生效，而 Hibernate 在同一批 flush 里**先 INSERT 后 DELETE**，
     * 于是"重算第二次"必定撞上 (member_id, tag_code) 唯一约束——第一次能过，第二次 500。
     */
    @Modifying(flushAutomatically = true, clearAutomatically = false)
    @Query("delete from MemberPersonaTagEntity t where t.memberId = :memberId")
    void deleteByMemberId(@Param("memberId") Long memberId);

    @Query("select t.tagCode, count(t) from MemberPersonaTagEntity t where t.memberId in :memberIds"
            + " group by t.tagCode order by count(t) desc")
    List<Object[]> countByTagsIn(@Param("memberIds") Collection<Long> memberIds);
}
