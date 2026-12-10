package com.rentease.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.ZoneId;

/** Fixes ISS-03: leases whose end date has passed are ended automatically every night. */
@Component
public class LeaseExpiryJob {

    private static final Logger log = LoggerFactory.getLogger(LeaseExpiryJob.class);
    private static final ZoneId MANILA = ZoneId.of("Asia/Manila");

    private final LeaseService leaseService;

    public LeaseExpiryJob(LeaseService leaseService) {
        this.leaseService = leaseService;
    }

    @Scheduled(cron = "0 5 0 * * *", zone = "Asia/Manila")
    public void run() {
        try {
            int ended = leaseService.expireOverdue(LocalDate.now(MANILA));
            log.info("Lease expiry job finished: {} lease(s) ended", ended);
        } catch (RuntimeException ex) {
            log.error("Lease expiry job failed", ex);
        }
    }
}
