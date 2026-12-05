package com.gym.fitness.module.campaign.repository;

import com.gym.fitness.module.campaign.entity.CampaignEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface CampaignRepository extends JpaRepository<CampaignEntity, Long> {

    List<CampaignEntity> findByVenueIdOrderByIdDesc(Long venueId);

    List<CampaignEntity> findAllByOrderByIdDesc();

    boolean existsByCouponTemplateId(Long couponTemplateId);

    boolean existsByCouponTemplateIdAndIdNot(Long couponTemplateId, Long id);
}
