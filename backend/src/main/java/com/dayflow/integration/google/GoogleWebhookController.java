package com.dayflow.integration.google;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
class GoogleWebhookController {

    private final GoogleWatchService watches;

    GoogleWebhookController(GoogleWatchService watches) {
        this.watches = watches;
    }

    @PostMapping(GoogleWatchService.WEBHOOK_PATH)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void receive(@RequestHeader(value = "X-Goog-Channel-ID", required = false) String channel,
                 @RequestHeader(value = "X-Goog-Resource-ID", required = false) String resource,
                 @RequestHeader(value = "X-Goog-Channel-Token", required = false) String token,
                 @RequestHeader(value = "X-Goog-Message-Number", required = false) String number,
                 @RequestHeader(value = "X-Goog-Resource-State", required = false) String state) {
        if (!watches.incomingEnabled()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (!watches.receive(channel, resource, token, number, state)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        }
    }
}
