package com.sisa.domain.organization.repository;

import static org.assertj.core.api.Assertions.assertThat;

import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.OrganizationStatus;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration.class)
@Transactional
public class BranchRepositoryTest {
  @Autowired private TenantRepository tenantRepository;
  @Autowired private BranchRepository branchRepository;
  @Autowired private EntityManager entityManager;

  @Test
  void findsBranchOnlyWithinItsTenant() {
    // 지점이 속할 회사와 비교할 다른 회사를 저장
    Tenant tenant = tenantRepository.save(Tenant.create("A社"));
    Tenant otherTenant = tenantRepository.save(Tenant.create("B社"));

    // A회사 소속 지점을 저장
    Branch saved = branchRepository.save(Branch.create(tenant.getId(), "  新宿店  ", null));
    Long branchId = saved.getId();

    // 저장 내용을 DB에 보내고, 이후 조회는 DB에서 다시 읽도록 하기
    entityManager.flush();
    entityManager.clear();

    // A회사 ID로 조회하면 지점이 나오고, 이름의 공백이 제거되어 있음
    Branch found = branchRepository.findByTenantIdAndId(tenant.getId(), branchId).orElseThrow();
    assertThat(found.getName()).isEqualTo("新宿店");
    assertThat(found.getCreatedAt()).isNotNull();
    assertThat(found.getUpdatedAt()).isAfterOrEqualTo(found.getCreatedAt());

    // 같은 지점 ID를 B회사 ID로 조회하면 결과가 없음
    assertThat(branchRepository.findByTenantIdAndId(otherTenant.getId(), branchId)).isEmpty();
  }

  @Test
  void detectsBranchNameOnlyWithinItsTenant() {
    //    지점이 속할 회사와 비교할 다른 회사 저장
    Tenant tenant = tenantRepository.save(Tenant.create("A社"));
    Tenant otherTenant = tenantRepository.save(Tenant.create("B社"));

    //    A회사 소속 지점 저장
    Branch saved = branchRepository.save(Branch.create(tenant.getId(), "  新宿店  ", null));
    String branchName = saved.getName();

    entityManager.flush();
    entityManager.clear();

    boolean found = branchRepository.existsByTenantIdAndName(tenant.getId(), branchName);
    assertThat(found).isTrue();

    //    같은 지점 이름이 B회사에는 없는지 확인
    assertThat(branchRepository.existsByTenantIdAndName(otherTenant.getId(), branchName)).isFalse();
  }

  @Test
  void listsActiveBranchesOnlyWithinItsTenant() {
    //    A회사 지점1, B회사 지점1 저장
    Tenant tenantA = tenantRepository.save(Tenant.create("A社"));
    Tenant tenantB = tenantRepository.save(Tenant.create("B社"));

    Branch branchA = branchRepository.save(Branch.create(tenantA.getId(), "新宿店", null));
    branchRepository.save(Branch.create(tenantB.getId(), "新宿店", null));

    Long expectedBranchId = branchA.getId();

    entityManager.flush();
    entityManager.clear();

    //    A회사에서 지점1(新宿店) 검색 시 첫 페이지 확인(B회사에 같은 이름인 지점1이 있어도 조회 X)
    Page<Branch> result =
        branchRepository.findByTenantIdAndStatus(
            tenantA.getId(), OrganizationStatus.ACTIVE, PageRequest.of(0, 1));

    assertThat(result.getContent()).extracting(Branch::getId).containsExactly(expectedBranchId);

    assertThat(result.getTotalElements()).isEqualTo(1L);
  }

  @Test
  void updatesBranchNameAndAddress() {
    Tenant tenant = tenantRepository.save(Tenant.create("A社"));
    Branch branch = branchRepository.save(Branch.create(tenant.getId(), "新宿店", null));
    Long tenantId = tenant.getId();
    Long branchId = branch.getId();

    branch.update("  新宿東口店  ", "東京都新宿区");

    entityManager.flush();
    entityManager.clear();

    //    update 시 반영 확인
    Branch updated = branchRepository.findByTenantIdAndId(tenant.getId(), branchId).orElseThrow();

    assertThat(updated.getTenantId()).isEqualTo(tenantId);
    assertThat(updated.getName()).isEqualTo("新宿東口店");
    assertThat(updated.getAddress()).isEqualTo("東京都新宿区");
    assertThat(updated.getStatus()).isEqualTo(OrganizationStatus.ACTIVE);
  }
}
