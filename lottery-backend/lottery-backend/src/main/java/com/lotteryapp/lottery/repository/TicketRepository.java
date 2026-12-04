package com.lotteryapp.lottery.repository;

import com.lotteryapp.lottery.domain.batch.Ticket;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TicketRepository extends JpaRepository<Ticket, Long> {
    interface BatchTicketCount {
        Long getBatchId();
        Long getTicketCount();
    }

    @org.springframework.data.jpa.repository.Query("select t.savedBatch.id as batchId, count(t) as ticketCount "
            + "from Ticket t where t.savedBatch.id in :batchIds group by t.savedBatch.id")
    List<BatchTicketCount> countForBatches(List<Long> batchIds);


    @org.springframework.data.jpa.repository.Query("select distinct t from Ticket t left join fetch t.picks where t.savedBatch.id = :id order by t.specNumber, t.ticketNumber")
    List<Ticket> findCheckTickets(Long id);

    List<Ticket> findBySavedBatch_IdOrderBySpecNumberAscTicketNumberAsc(Long savedBatchId);
}
