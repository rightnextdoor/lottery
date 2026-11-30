package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.seed.SeedVersion;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface SeedVersionRepository extends JpaRepository<SeedVersion, Long> {

    Optional<SeedVersion> findBySeedKeyIgnoreCase(String seedKey);

    boolean existsBySeedKeyIgnoreCase(String seedKey);
}
