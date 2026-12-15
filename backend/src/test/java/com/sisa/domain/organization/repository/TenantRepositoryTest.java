package com.sisa.domain.organization.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
public class TenantRepositoryTest {
  @Autowired private TenantRepository tenantRepository;

  @Autowired private EntityManager entityManager;

  @Test
  void savesAndFindsTenant() {
    //    저장하고 생성된 ID 가져오기
    Tenant saved = createTenant("   A社　　　");
    Long id = saved.getId();
    assertThat(id).isNotNull();

    //    DB에 반영 후 JPA가 기억하던 객체 비우기
    entityManager.flush();
    entityManager.clear();

    //    같은 ID로 DB에서 읽고 상태가 ACTIVE인지 확인
    Tenant found = tenantRepository.findById(id).orElseThrow();
    assertThat(found.getStatus()).isEqualTo(OrganizationStatus.ACTIVE);
    assertThat(found.getCreatedAt()).isNotNull();
    assertThat(found.getUpdatedAt()).isAfterOrEqualTo(found.getCreatedAt());
  }

  @Test
  void findByIdAndStatus() {
    //    ACTIVE 상태의 회사를 저장하고 생성된 ID 가져오기
    Tenant saved = createTenant("A社");
    Long id = saved.getId();
    assertThat(id).isNotNull();

    //    DB에 반영 후 JPA가 기억하던 객체 비우기
    entityManager.flush();
    entityManager.clear();

    //    같은 회사가 ACTIVE 조건으로는 조회되고, INACTIVE 조건으로는 조회되지 않는지 확인
    assertThat(tenantRepository.findByIdAndStatus(id, OrganizationStatus.ACTIVE)).isPresent();
    assertThat(tenantRepository.findByIdAndStatus(id, OrganizationStatus.INACTIVE)).isEmpty();
  }

  @Test
  void findsTenantForUpdateById() {
    //    회사 저장 후 생성된 ID 가져오기
    Tenant saved = createTenant("A社");
    Long id = saved.getId();
    assertThat(id).isNotNull();

    entityManager.flush();
    entityManager.clear();

    Tenant found = tenantRepository.findForUpdate(id).orElseThrow();
    assertThat(found.getId()).isEqualTo(id);
  }

  @Test
  void renamesTenant() {
    //    A회사 저장 후 그 회사의 ID 기억하기
    Tenant saved = createTenant("A社");
    Long id = saved.getId();

    //    방금 저장한 회사의 이름 바꾸기
    saved.rename("　B社　");

    //    이름 변경까지 DB에 반영 후 JPA가 기억하던 객체 비우기
    entityManager.flush();
    entityManager.clear();

    //    처음 기억한 ID로 DB에서 조회하기
    Tenant updated = tenantRepository.findById(id).orElseThrow();

    //    회사의 이름이 바뀌고, 상태 유지되고 있는지 확인
    assertThat(updated.getName()).isEqualTo("B社");
    assertThat(updated.getStatus()).isEqualTo(OrganizationStatus.ACTIVE);
  }

  private Tenant createTenant(String name) {
    return tenantRepository.save(Tenant.create(name));
  }
}
