package com.gym.fitness;

import com.gym.fitness.config.DemoDataInitializer;
import com.gym.fitness.module.auth.entity.SysUserEntity;
import com.gym.fitness.module.auth.repository.SysUserRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * F03 回归：演示初始化只能创建缺失账号，不能把已有账号重新启用或覆盖归属。
 * 刻意使用独立内存库，避免触碰本机 H2/PostgreSQL 文件。
 */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:demo_seed_safety;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;NON_KEYWORDS=ROLE",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "app.ai.enabled=false",
        "fitness.operations.enabled=false"})
class DemoSeederSafetyTest {

    @Autowired DemoDataInitializer initializer;
    @Autowired SysUserRepository users;

    @Test
    @DisplayName("F03 已停用账号再跑演示初始化仍保持停用，角色/门店/强制改密/口令都不被覆盖")
    void demoSeederMustNotReactivateAnExistingDisabledAccount() throws Exception {
        SysUserEntity reception = users.findByUsername("reception").orElseThrow();
        Long originalRole = reception.getRoleId();
        Long originalVenue = reception.getVenueId();
        String originalPassword = reception.getPasswordHash();
        String originalName = reception.getRealName();
        String originalEmail = reception.getEmail();

        reception.setStatus("DISABLED");
        reception.setMustChangePassword(true);
        reception.setRealName("用户自己改过的姓名");
        reception.setEmail("changed@example.com");
        users.saveAndFlush(reception);

        // 再次执行演示初始化（模拟 prod,demo 或非 prod 环境重复灌种子）。
        initializer.run(new DefaultApplicationArguments(new String[0]));

        SysUserEntity after = users.findByUsername("reception").orElseThrow();
        assertThat(after.getStatus()).as("已停用账号不能被重新启用").isEqualTo("DISABLED");
        assertThat(after.getMustChangePassword()).as("强制改密标记不能被清除").isTrue();
        assertThat(after.getRoleId()).as("角色不能被覆盖").isEqualTo(originalRole);
        assertThat(after.getVenueId()).as("门店不能被覆盖").isEqualTo(originalVenue);
        assertThat(after.getPasswordHash()).as("口令哈希不能被覆盖").isEqualTo(originalPassword);
        assertThat(after.getRealName()).as("姓名不能被覆盖").isEqualTo("用户自己改过的姓名");
        assertThat(after.getEmail()).as("邮箱不能被覆盖").isEqualTo("changed@example.com");
        assertThat(originalName).isNotBlank();
        assertThat(originalEmail).isNotBlank();
    }
}
