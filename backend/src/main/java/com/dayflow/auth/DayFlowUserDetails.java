package com.dayflow.auth;

import java.util.List;

import com.dayflow.user.User;

import org.springframework.security.core.authority.SimpleGrantedAuthority;

public final class DayFlowUserDetails extends org.springframework.security.core.userdetails.User {

    private final long id;

    DayFlowUserDetails(User user) {
        super(user.getEmail(), user.getPasswordHash(), List.of(new SimpleGrantedAuthority("ROLE_USER")));
        this.id = user.getId();
    }

    public long id() {
        return id;
    }
}
