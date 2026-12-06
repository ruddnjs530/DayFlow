package com.dayflow.habit;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface HabitCheckRepository extends JpaRepository<HabitCheck, Long> {

    Optional<HabitCheck> findByHabitIdAndCheckDate(long habitId, LocalDate checkDate);

    @Query("select c.habit.id from HabitCheck c where c.habit.userId = :userId and c.checkDate = :date")
    Set<Long> findCompletedHabitIds(long userId, LocalDate date);

    @Query("""
            select c.habit.id as habitId, c.checkDate as checkedOn
            from HabitCheck c where c.habit.userId = :userId
            """)
    List<CheckedDate> findCheckedDates(long userId);

    interface CheckedDate {
        Long getHabitId();
        LocalDate getCheckedOn();
    }
}
