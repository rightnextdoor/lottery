package com.lotteryapp.lottery.service;

import java.util.Map;

public class HistoryImportNotReadyException extends RuntimeException {
    private final Map<String, Object> readiness;

    public HistoryImportNotReadyException(Map<String, Object> readiness) {
        super("Required draw history is not ready");
        this.readiness = readiness;
    }

    public Map<String, Object> getReadiness() { return readiness; }
}
