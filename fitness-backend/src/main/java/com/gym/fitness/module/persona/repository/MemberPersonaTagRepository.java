package com.gym.fitness.module.persona.repository;

import com.gym.fitness.module.persona.entity.MemberPersonaTagEntity;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.List;

public interface MemberPersonaTagRepository extends JpaRepository<MemberPersonaTagEntity, Long> {

    List<MemberPersonaTagEntity> findByMemberId(Long memberId);

    List<MemberPersonaTagEntity> findByMemberIdIn(Collection<Long> memberIds);

    void deleteByMemberId(Long memberId);

    @Query("select t.tagCode, count(t) from MemberPersonaTagEntity t where t.memberId in :memberIds"
            + " group by t.tagCode order by count(t) desc")
    List<Object[]> countByTagsIn(@Param("memberIds") Collection<Long> memberIds);
}
