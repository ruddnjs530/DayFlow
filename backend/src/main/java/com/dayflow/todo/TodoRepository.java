package com.dayflow.todo;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface TodoRepository extends JpaRepository<Todo, Long> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Todo> findByIdAndUserId(long id, long userId);

    @Query("""
            select t from Todo t
            where t.userId = :userId and (:completed is null or t.completed = :completed)
                and (:from is null or (t.dueAt >= :from and t.dueAt < :to))
            order by t.completed, case when t.dueAt is null then 1 else 0 end, t.dueAt, t.id
            """)
    List<Todo> findFiltered(long userId, Boolean completed, LocalDateTime from, LocalDateTime to);
}
