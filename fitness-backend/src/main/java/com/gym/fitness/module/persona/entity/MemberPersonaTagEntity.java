package com.gym.fitness.module.persona.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.CreationTimestamp;

import java.time.LocalDateTime;

/** 画像标签：规则命中即打，用于人群筛选。 */
@Entity
@Table(name = "member_persona_tag")
@Getter
@Setter
@NoArgsConstructor
public class MemberPersonaTagEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "member_id", nullable = false)
    private Long memberId;

    @Column(name = "tag_code", nullable = false, length = 32)
    private String tagCode;

    @Column(name = "tag_type", nullable = false, length = 16)
    private String tagType;

    @CreationTimestamp
    @Column(name = "created_at", nullable = false, updatable = false)
    private LocalDateTime createdAt;
}
