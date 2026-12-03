package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.batch.generator.GameGenerationChoices;
import org.springframework.data.jpa.repository.JpaRepository;

public interface GameGenerationChoicesRepository extends JpaRepository<GameGenerationChoices, Long> {}
