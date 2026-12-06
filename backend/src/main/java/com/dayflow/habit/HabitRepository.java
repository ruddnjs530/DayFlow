package com.dayflow.habit;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

public interface HabitRepository extends JpaRepository<Habit, Long> {

    List<Habit> findByUserIdOrderById(long userId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<Habit> findByIdAndUserId(long id, long userId);
}
