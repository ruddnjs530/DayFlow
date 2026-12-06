CREATE TABLE calendar_events (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    title VARCHAR(150) NOT NULL,
    description TEXT NULL,
    start_at DATETIME(6) NOT NULL,
    end_at DATETIME(6) NOT NULL,
    all_day BOOLEAN NOT NULL,
    source ENUM('LOCAL', 'GOOGLE') NOT NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_calendar_events_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT ck_calendar_events_time CHECK (end_at >= start_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE todos (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    title VARCHAR(150) NOT NULL,
    description TEXT NULL,
    due_at DATETIME(6) NULL,
    priority ENUM('LOW', 'NORMAL', 'HIGH') NOT NULL,
    completed BOOLEAN NOT NULL,
    completed_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_todos_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE habits (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    name VARCHAR(100) NOT NULL,
    description VARCHAR(500) NULL,
    active BOOLEAN NOT NULL,
    started_on DATE NOT NULL,
    archived_on DATE NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_habits_user FOREIGN KEY (user_id) REFERENCES users (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE habit_checks (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    habit_id BIGINT NOT NULL,
    check_date DATE NOT NULL,
    completed_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_habit_checks_habit FOREIGN KEY (habit_id) REFERENCES habits (id),
    CONSTRAINT uk_habit_checks_date UNIQUE (habit_id, check_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE daily_journals (
    id BIGINT NOT NULL AUTO_INCREMENT PRIMARY KEY,
    user_id BIGINT NOT NULL,
    entry_date DATE NOT NULL,
    content TEXT NOT NULL,
    mood VARCHAR(30) NULL,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_daily_journals_user FOREIGN KEY (user_id) REFERENCES users (id),
    CONSTRAINT uk_daily_journals_date UNIQUE (user_id, entry_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
