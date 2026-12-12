package repository;

import com.sisa.domain.organization.entity.Tenant;
import com.sisa.domain.organization.repository.TenantRepository;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

@SpringBootTest
@ActiveProfiles("test")
@Import(TestConfiguration.class)
@Transactional
public class TenantRepositoryTest {
  @Autowired private TenantRepository tenantRepository;

  @Autowired private EntityManager entityManager;
}

@Test
void saveAndFindsTenant() {
//    저장하고 생성된 ID 가져오기
  Tenant saved = tenantRepository.save(Tenant.create("   A社　　　"))；
  Long id = saved.getId();
  assertThat(id).isNotNull();
}
