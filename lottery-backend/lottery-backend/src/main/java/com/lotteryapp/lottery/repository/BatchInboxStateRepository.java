package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.batch.BatchInboxState;
import org.springframework.data.jpa.repository.*;
import jakarta.persistence.LockModeType;
import java.util.Optional;

public interface BatchInboxStateRepository extends JpaRepository<BatchInboxState, Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from BatchInboxState s where s.id = 1")
    Optional<BatchInboxState> lockState();
}
