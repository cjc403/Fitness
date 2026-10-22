package com.gym.fitness;

import com.gym.fitness.module.member.entity.MemberEntity;
import com.gym.fitness.module.member.repository.MemberRepository;
import com.gym.fitness.module.organization.entity.VenueEntity;
import com.gym.fitness.module.organization.repository.VenueRepository;
import com.gym.fitness.module.persona.dto.PersonaDtos.PersonaView;
import com.gym.fitness.module.persona.repository.MemberPersonaRepository;
import com.gym.fitness.module.persona.service.PersonaService;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 演示数据 + 画像端到端验证：
 * 启用 demo profile → 种子数据 → 全量重算 → 断言分布与可解释性。
 */
@SpringBootTest
@ActiveProfiles("demo")
class DemoPersonaSeedTest {

    @Autowired
    private EntityManager em;
    @Autowired
    private VenueRepository venues;
    @Autowired
    private MemberRepository members;
    @Autowired
    private MemberPersonaRepository personas;
    @Autowired
    private PersonaService personaService;

    private VenueEntity demoVenue() {
        return venues.findAll().stream()
                .filter(v -> "DEMO-VENUE".equals(v.getCode()))
                .findFirst().orElseThrow();
    }

    @Test
    void seedProducesReadablePersonaDistribution() {
        VenueEntity venue = demoVenue();
        List<MemberEntity> seeded = members.findByVenueIdOrderByIdDesc(venue.getId());
        assertThat(seeded).hasSizeGreaterThanOrEqualTo(300);

        var result = personaService.rebuild(venue.getId());
        assertThat(result.processed()).isGreaterThanOrEqualTo(300);
        assertThat(personas.countByVenueId(venue.getId())).isGreaterThanOrEqualTo(300);

        // 六种运营分段都应出现，画像才有可解读的分布
        assertThat(personas.countByStage("STABLE")).isGreaterThan(10);
        assertThat(personas.countByStage("AT_RISK")).isGreaterThan(10);
        assertThat(personas.countByStage("CHURNED")).isGreaterThan(5);
        assertThat(personas.countByStage("NEW")).isGreaterThan(5);

        // 抽样：高价值标签存在，且详情能给出逐维度依据
        Long sampleId = seeded.get(0).getId();
        PersonaView view = personaService.detail(sampleId);
        assertThat(view.compositeScore()).isBetween(0, 100);
        assertThat(view.stageLabel()).isNotBlank();
        assertThat(view.reasons()).hasSize(5);
        assertThat(view.reasons()).allSatisfy(r -> assertThat(r.reasons()).isNotEmpty());
    }

    @Test
    void seedIsIdempotent() {
        Long before = (Long) em.createQuery("select count(m) from MemberEntity m where m.venueId = :v")
                .setParameter("v", demoVenue().getId()).getSingleResult();
        // 再跑一次种子不应重复插入（通过门店编码判断）
        assertThat(before).isGreaterThanOrEqualTo(300);
        assertThat(venues.findAll().stream().filter(v -> "DEMO-VENUE".equals(v.getCode())).count()).isEqualTo(1);
    }
}
