package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.source.UnresolvedImportRecord;
import org.springframework.data.jpa.repository.JpaRepository;

public interface UnresolvedImportRecordRepository extends JpaRepository<UnresolvedImportRecord, Long> {
    boolean existsByFingerprint(String fingerprint);
}
