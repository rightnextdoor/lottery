package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.batch.Ticket;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TicketRepository extends JpaRepository<Ticket, Long> {

    @org.springframework.data.jpa.repository.Query("select distinct t from Ticket t left join fetch t.picks where t.savedBatch.id = :id order by t.specNumber, t.ticketNumber")
    List<Ticket> findCheckTickets(Long id);

    List<Ticket> findBySavedBatch_IdOrderBySpecNumberAscTicketNumberAsc(Long savedBatchId);
}
