package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.batch.RetentionReview;
import org.springframework.data.jpa.repository.*;
import jakarta.persistence.LockModeType;
import java.util.*;

public interface RetentionReviewRepository extends JpaRepository<RetentionReview, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from RetentionReview r where r.id = :id")
    Optional<RetentionReview> lockById(String id);
    List<RetentionReview> findAllByOrderByCreatedAtAsc();
}
