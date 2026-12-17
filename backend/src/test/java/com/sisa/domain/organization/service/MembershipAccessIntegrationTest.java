package com.sisa.domain.organization.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sisa.domain.organization.access.BranchAction;
import com.sisa.domain.organization.access.MembershipAccess;
import com.sisa.domain.organization.entity.Branch;
import com.sisa.domain.organization.entity.BranchMembership;
import com.sisa.domain.organization.entity.BranchRole;
import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.entity.TenantMembership;
import com.sisa.domain.organization.entity.TenantRole;
import com.sisa.domain.organization.error.OrganizationErrorCode;
import com.sisa.domain.organization.repository.BranchMembershipRepository;
import com.sisa.domain.organization.repository.BranchRepository;
import com.sisa.domain.organization.repository.TenantMembershipRepository;
import com.sisa.domain.organization.repository.TenantRepository;
import com.sisa.domain.user.entity.User;
import com.sisa.domain.user.repository.UserRepository;
import com.sisa.global.error.BusinessException;
import com.sisa.support.container.TestcontainersConfiguration;
import jakarta.persistence.EntityManager;
import java.time.LocalDateTime;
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
public class MembershipAccessIntegrationTest {

  private static final LocalDateTime JOINED_AT = LocalDateTime.of(2026, 12, 15, 9, 0);

  @Autowired private MembershipAccess membershipAccess;
  @Autowired private UserRepository userRepository;
  @Autowired private TenantRepository tenantRepository;
  @Autowired private BranchRepository branchRepository;
  @Autowired private TenantMembershipRepository tenantMembershipRepository;
  @Autowired private BranchMembershipRepository branchMembershipRepository;
  @Autowired private EntityManager entityManager;

  // 활성 회사 소속 접근 허용
  @Test
  void allowsActiveTenantMembership() {
    Tenant tenant = createTenant("A会社");
    User user = createUser();

    createTenantMembership(tenant, user, TenantRole.MEMBER);

    flushAndClear();

    assertThatCode(() -> membershipAccess.requireTenant(user.getId(), tenant.getId()))
        .doesNotThrowAnyException();
  }

  // 회사 소속이 없는 회원의 접근 거부
  @Test
  void rejectsNonmemberWithSameErrorForExistingAndMissingTenant() {
    Tenant tenant = createTenant("A会社");
    User user = createUser();

    flushAndClear();

    assertTenantAccessRejected(user, tenant, OrganizationErrorCode.MEMBERSHIP_REQUIRED);
    assertThatThrownBy(() -> membershipAccess.requireTenant(user.getId(), Long.MAX_VALUE))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception ->
                assertThat(exception.getErrorCode())
                    .isEqualTo(OrganizationErrorCode.MEMBERSHIP_REQUIRED));
  }

  // 비활성 회사 소속의 접근 거부
  @Test
  void rejectsInactiveTenantMembership() {
    Tenant tenant = createTenant("A会社");
    User user = createUser();

    TenantMembership membership = createTenantMembership(tenant, user, TenantRole.MEMBER);
    membership.deactivate(JOINED_AT.plusDays(1));

    flushAndClear();

    assertTenantAccessRejected(user, tenant, OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  // 비활성 회사 접근 거부
  @Test
  void rejectsInactiveTenant() {
    Tenant tenant = createTenant("A会社");
    User user = createUser();

    createTenantMembership(tenant, user, TenantRole.HQ_ADMIN);

    entityManager.flush();

    entityManager
        .createNativeQuery("UPDATE tenants SET status = 'INACTIVE' WHERE id = :id")
        .setParameter("id", tenant.getId())
        .executeUpdate();

    entityManager.clear();

    assertTenantAccessRejected(user, tenant, OrganizationErrorCode.NOT_FOUND);
  }

  // 이메일 인증을 완료하지 않은 회원의 접근 거부
  @Test
  void rejectsPendingUser() {
    Tenant tenant = createTenant("A会社");

    User user = userRepository.save(User.createPending("pending@abc.com", "社員A"));

    createTenantMembership(tenant, user, TenantRole.MEMBER);

    flushAndClear();

    assertTenantAccessRejected(user, tenant, OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  // HQ_ADMIN은 지점 소속 없이 지점 관리 가능
  @Test
  void allowsHqAdminToManageBranchWithoutBranchMembership() {
    Tenant tenant = createTenant("A会社");
    Branch branch = createBranch(tenant, "新宿店");
    User user = createUser();

    createTenantMembership(tenant, user, TenantRole.HQ_ADMIN);

    flushAndClear();

    assertBranchAccessAllowed(user, tenant, branch, BranchAction.UPDATE_BRANCH);
    assertBranchAccessAllowed(user, tenant, branch, BranchAction.DISTRIBUTE_TASK);
    assertBranchAccessRejected(
        user, tenant, branch, BranchAction.ASSIGN_TASK, OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  // HQ_ADMIN이라도 다른 회사의 지점에는 접근 불가
  @Test
  void rejectsHqAdminAccessToAnotherTenantBranch() {
    Tenant tenantA = createTenant("A会社");
    Tenant tenantB = createTenant("B会社");

    Branch branchA = createBranch(tenantA, "新宿店");
    Branch branchB = createBranch(tenantB, "渋谷店");

    User user = createUser();

    createTenantMembership(tenantA, user, TenantRole.HQ_ADMIN);
    createTenantMembership(tenantB, user, TenantRole.HQ_ADMIN);

    flushAndClear();

    assertBranchAccessAllowed(user, tenantA, branchA, BranchAction.VIEW_BRANCH);

    assertBranchAccessAllowed(user, tenantB, branchB, BranchAction.VIEW_BRANCH);

    assertBranchAccessRejected(
        user, tenantA, branchB, BranchAction.VIEW_BRANCH, OrganizationErrorCode.NOT_FOUND);
    assertBranchAccessRejected(
        user, tenantA, branchB, BranchAction.DISTRIBUTE_TASK, OrganizationErrorCode.NOT_FOUND);

    assertBranchAccessRejected(
        user, tenantB, branchA, BranchAction.VIEW_BRANCH, OrganizationErrorCode.NOT_FOUND);
  }

  // HQ_ADMIN도 지점 소속 없이는 지점 게시판 접근 불가
  @Test
  void rejectsHqAdminBoardAccessWithoutBranchMembership() {
    Tenant tenant = createTenant("A会社");
    Branch branch = createBranch(tenant, "新宿店");
    User user = createUser();

    createTenantMembership(tenant, user, TenantRole.HQ_ADMIN);

    flushAndClear();

    assertBranchAccessRejected(
        user, tenant, branch, BranchAction.READ_BOARD, OrganizationErrorCode.MEMBERSHIP_REQUIRED);

    assertBranchAccessRejected(
        user, tenant, branch, BranchAction.WRITE_BOARD, OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  // 활성 지점 소속이 있는 HQ_ADMIN의 게시판 접근 허용
  @Test
  void allowsHqAdminBoardAccessWithActiveBranchMembership() {
    Tenant tenant = createTenant("A会社");
    Branch branch = createBranch(tenant, "新宿店");
    User user = createUser();

    TenantMembership membership = createTenantMembership(tenant, user, TenantRole.HQ_ADMIN);

    createBranchMembership(tenant, branch, membership, BranchRole.STAFF);

    flushAndClear();

    assertBranchAccessAllowed(user, tenant, branch, BranchAction.READ_BOARD);

    assertBranchAccessAllowed(user, tenant, branch, BranchAction.WRITE_BOARD);
  }

  // HQ_ADMIN은 지점 소속이 있어도 업무 직접 수행 불가
  @Test
  void rejectsHqAdminTaskExecutionWithBranchMembership() {
    Tenant tenant = createTenant("A会社");
    Branch branch = createBranch(tenant, "新宿店");
    User user = createUser();

    TenantMembership membership = createTenantMembership(tenant, user, TenantRole.HQ_ADMIN);

    createBranchMembership(tenant, branch, membership, BranchRole.MANAGER);

    flushAndClear();

    assertBranchAccessRejected(
        user, tenant, branch, BranchAction.EXECUTE_TASK, OrganizationErrorCode.FORBIDDEN);
  }

  // MANAGER의 업무 담당자 지정 허용
  @Test
  void allowsManagerToAssignTask() {
    Tenant tenant = createTenant("A会社");
    Branch branch = createBranch(tenant, "新宿店");
    User user = createUser();

    TenantMembership membership = createTenantMembership(tenant, user, TenantRole.MEMBER);

    createBranchMembership(tenant, branch, membership, BranchRole.MANAGER);

    flushAndClear();

    assertBranchAccessAllowed(user, tenant, branch, BranchAction.ASSIGN_TASK);
    assertBranchAccessRejected(
        user, tenant, branch, BranchAction.DISTRIBUTE_TASK, OrganizationErrorCode.FORBIDDEN);
  }

  // STAFF의 업무 담당자 지정 거부
  @Test
  void rejectsStaffTaskAssignment() {
    Tenant tenant = createTenant("A会社");
    Branch branch = createBranch(tenant, "新宿店");
    User user = createUser();

    TenantMembership membership = createTenantMembership(tenant, user, TenantRole.MEMBER);

    createBranchMembership(tenant, branch, membership, BranchRole.STAFF);

    flushAndClear();

    assertBranchAccessRejected(
        user, tenant, branch, BranchAction.ASSIGN_TASK, OrganizationErrorCode.FORBIDDEN);
    assertBranchAccessRejected(
        user, tenant, branch, BranchAction.DISTRIBUTE_TASK, OrganizationErrorCode.FORBIDDEN);
  }

  // 비활성 지점 접근 거부
  @Test
  void rejectsInactiveBranch() {
    Tenant tenant = createTenant("A会社");
    Branch branch = createBranch(tenant, "新宿店");
    User user = createUser();

    createTenantMembership(tenant, user, TenantRole.HQ_ADMIN);

    entityManager.flush();

    entityManager
        .createNativeQuery("UPDATE branches SET status = 'INACTIVE' WHERE id = :id")
        .setParameter("id", branch.getId())
        .executeUpdate();

    entityManager.clear();

    assertBranchAccessRejected(
        user, tenant, branch, BranchAction.VIEW_BRANCH, OrganizationErrorCode.NOT_FOUND);
    assertBranchAccessRejected(
        user, tenant, branch, BranchAction.DISTRIBUTE_TASK, OrganizationErrorCode.NOT_FOUND);
  }

  // 비활성 지점 소속의 접근 거부
  @Test
  void rejectsInactiveBranchMembership() {
    Tenant tenant = createTenant("A会社");
    Branch branch = createBranch(tenant, "新宿店");
    User user = createUser();

    TenantMembership membership = createTenantMembership(tenant, user, TenantRole.MEMBER);

    BranchMembership branchMembership =
        createBranchMembership(tenant, branch, membership, BranchRole.MANAGER);

    branchMembership.unassign(JOINED_AT.plusDays(1));

    flushAndClear();

    assertBranchAccessRejected(
        user, tenant, branch, BranchAction.VIEW_BRANCH, OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  // 동일 회사라도 소속되지 않은 지점에는 접근 불가
  @Test
  void rejectsAccessToUnassignedBranch() {
    Tenant tenant = createTenant("A会社");
    Branch branchA = createBranch(tenant, "新宿店");
    Branch branchB = createBranch(tenant, "渋谷店");
    User user = createUser();

    TenantMembership membership = createTenantMembership(tenant, user, TenantRole.MEMBER);

    createBranchMembership(tenant, branchA, membership, BranchRole.MANAGER);

    flushAndClear();

    assertBranchAccessAllowed(user, tenant, branchA, BranchAction.VIEW_BRANCH);

    assertBranchAccessRejected(
        user, tenant, branchB, BranchAction.VIEW_BRANCH, OrganizationErrorCode.MEMBERSHIP_REQUIRED);
  }

  // 동일 회원의 지점별 역할에 따른 권한 검증
  @Test
  void validatesDifferentRolesAcrossBranches() {
    Tenant tenant = createTenant("A会社");
    Branch branchA = createBranch(tenant, "新宿店");
    Branch branchB = createBranch(tenant, "渋谷店");
    User user = createUser();

    TenantMembership membership = createTenantMembership(tenant, user, TenantRole.MEMBER);

    createBranchMembership(tenant, branchA, membership, BranchRole.MANAGER);
    createBranchMembership(tenant, branchB, membership, BranchRole.STAFF);

    flushAndClear();

    assertBranchAccessAllowed(user, tenant, branchA, BranchAction.ASSIGN_TASK);

    assertBranchAccessRejected(
        user, tenant, branchB, BranchAction.ASSIGN_TASK, OrganizationErrorCode.FORBIDDEN);

    assertBranchAccessAllowed(user, tenant, branchA, BranchAction.EXECUTE_TASK);

    assertBranchAccessAllowed(user, tenant, branchB, BranchAction.EXECUTE_TASK);
  }

  private Tenant createTenant(String name) {
    return tenantRepository.save(Tenant.create(name));
  }

  private Branch createBranch(Tenant tenant, String name) {
    return branchRepository.save(Branch.create(tenant.getId(), name, null));
  }

  private User createUser() {
    return userRepository.save(User.createVerified("abc@abc.com", "社員A", JOINED_AT));
  }

  private TenantMembership createTenantMembership(Tenant tenant, User user, TenantRole role) {
    return tenantMembershipRepository.save(
        TenantMembership.join(tenant.getId(), user.getId(), role, JOINED_AT));
  }

  private BranchMembership createBranchMembership(
      Tenant tenant, Branch branch, TenantMembership membership, BranchRole role) {
    return branchMembershipRepository.save(
        BranchMembership.assign(
            tenant.getId(), branch.getId(), membership.getId(), role, JOINED_AT));
  }

  private void flushAndClear() {
    entityManager.flush();
    entityManager.clear();
  }

  private void assertTenantAccessRejected(
      User user, Tenant tenant, OrganizationErrorCode errorCode) {
    assertThatThrownBy(() -> membershipAccess.requireTenant(user.getId(), tenant.getId()))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(errorCode));
  }

  private void assertBranchAccessAllowed(
      User user, Tenant tenant, Branch branch, BranchAction action) {
    assertThatCode(
            () ->
                membershipAccess.requireBranch(
                    user.getId(), tenant.getId(), branch.getId(), action))
        .doesNotThrowAnyException();
  }

  private void assertBranchAccessRejected(
      User user,
      Tenant tenant,
      Branch branch,
      BranchAction action,
      OrganizationErrorCode errorCode) {
    assertThatThrownBy(
            () ->
                membershipAccess.requireBranch(
                    user.getId(), tenant.getId(), branch.getId(), action))
        .isInstanceOfSatisfying(
            BusinessException.class,
            exception -> assertThat(exception.getErrorCode()).isEqualTo(errorCode));
  }
}
