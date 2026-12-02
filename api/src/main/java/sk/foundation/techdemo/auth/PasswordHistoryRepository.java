package sk.foundation.techdemo.auth;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PasswordHistoryRepository extends JpaRepository<PasswordHistory, Long> {

	List<PasswordHistory> findTop5ByUserIdOrderByChangedAtDesc(Long userId);
}
