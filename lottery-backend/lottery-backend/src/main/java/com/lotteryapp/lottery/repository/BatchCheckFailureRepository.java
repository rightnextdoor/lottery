package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.batch.BatchCheckFailure;
import org.springframework.data.jpa.repository.JpaRepository;

public interface BatchCheckFailureRepository extends JpaRepository<BatchCheckFailure, Long> {}
