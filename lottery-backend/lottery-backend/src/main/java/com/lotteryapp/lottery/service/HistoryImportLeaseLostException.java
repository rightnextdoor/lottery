package com.lotteryapp.lottery.service;

final class HistoryImportLeaseLostException extends RuntimeException {
    HistoryImportLeaseLostException() { super("History import was superseded, its lease expired, or the game format changed"); }
}

