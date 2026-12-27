package com.turkerozturk.dtt.mobile;

import com.turkerozturk.dtt.service.IdleClock;
import com.turkerozturk.dtt.service.IdleClock.Snapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.springframework.http.HttpStatus.*;

/**
 * The server never connects to a handset. An active receiver checks in and acknowledges
 * after saving the clock locally. Short-lived offers disappear on restart or expiry.
 */
@Service
@RequiredArgsConstructor
public class IdleHandoff {
    private static final long ONLINE = 25_000, TIMEOUT = 45_000, RETAIN = 120_000;
    private final MobileSync sync;
    private final IdleClock clock;
    private final Map<Key, Peer> peers = new HashMap<>();

    private record Key(String database, UUID device) {}
    public record Phone(UUID device, long since, boolean shared) {}
    public record Directory(String database, Snapshot clock, List<Phone> phones) {}
    public record Contact(UUID device, long since, long now, String zone, UUID receipt, Boolean saved, boolean shared) {}
    public record Offer(UUID ticket, long expected, long until) {}
    public record Response(Snapshot clock, Offer offer, boolean sharedIdle) {}
    public record Send(String database, UUID device, long phoneSince, long webSince) {}
    public record Resume(String database, long webSince, long recordedUntil) {}
    public record Publish(long since, long now, String zone, long webSince) {}
    public enum Outcome { WAITING, SAVED, DECLINED, EXPIRED }
    public record Status(UUID ticket, Outcome outcome) {}

    private static final class Peer {
        long seen, since, webSince;
        boolean shared;
        Offer offer;
        Outcome outcome;
        void check(Snapshot current) {
            if (outcome != Outcome.WAITING) return;
            if (current.now() >= offer.until()) outcome = Outcome.EXPIRED;
            else if (!current.available() || current.since() != webSince) outcome = Outcome.DECLINED;
        }
    }

    private void clean(long now) {
        peers.values().removeIf(p -> now - p.seen > RETAIN || now < p.seen);
    }

    private void validate(Snapshot view, long since, long now, String zone) {
        if (!view.zone().equals(zone) || since <= 0 || since > now
                || now < view.now() - 10_000 || now > view.now() + 10_000)
            throw new ResponseStatusException(BAD_REQUEST);
    }

    public synchronized Directory directory() {
        String db = sync.identity();
        var web = clock.snapshot();
        clean(web.now());
        var phones = peers.entrySet().stream()
                .filter(e -> db.equals(e.getKey().database()) && web.now() - e.getValue().seen < ONLINE)
                .map(e -> new Phone(e.getKey().device(), e.getValue().since, e.getValue().shared))
                .sorted(java.util.Comparator.comparing(Phone::device)).toList();
        return new Directory(db, web, phones);
    }

    public synchronized Status send(Send request) {
        sync.checkIdentity(request.database());
        var web = clock.snapshot();
        clean(web.now());
        Peer p = peers.get(new Key(request.database(), request.device()));
        if (p == null || web.now() - p.seen >= ONLINE || p.since != request.phoneSince()
                || web.since() == null || web.since() != request.webSince())
            throw new ResponseStatusException(CONFLICT);
        if (!web.available()) throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
        p.check(web);
        if (p.outcome != Outcome.WAITING) {
            p.offer = new Offer(UUID.randomUUID(), p.since, web.now() + TIMEOUT);
            p.webSince = web.since();
            p.outcome = Outcome.WAITING;
        }
        return new Status(p.offer.ticket(), p.outcome);
    }

    public synchronized Status status(UUID ticket) {
        var web = clock.snapshot();
        String db = sync.identity();
        clean(web.now());
        for (var entry : peers.entrySet()) {
            Peer p = entry.getValue();
            if (entry.getKey().database().equals(db) && p.offer != null && p.offer.ticket().equals(ticket)) {
                p.check(web);
                return new Status(ticket, p.outcome);
            }
        }
        return new Status(ticket, Outcome.EXPIRED);
    }

    public synchronized Response contact(String db, Contact contact) {
        sync.checkIdentity(db);
        var web = clock.snapshot();
        validate(web, contact.since(), contact.now(), contact.zone());
        if (contact.device() == null) throw new ResponseStatusException(BAD_REQUEST);
        clean(web.now());
        Key key = new Key(db, contact.device());
        if (!peers.containsKey(key) && peers.size() >= 64) throw new ResponseStatusException(TOO_MANY_REQUESTS);
        Peer p = peers.computeIfAbsent(key, unused -> new Peer());
        p.seen = web.now();
        p.since = contact.since();
        p.shared = contact.shared();
        if (p.outcome == Outcome.WAITING) {
            if (web.now() >= p.offer.until()) p.outcome = Outcome.EXPIRED;
            else if (p.offer.ticket().equals(contact.receipt())) {
                p.outcome = Boolean.TRUE.equals(contact.saved()) && p.since == p.webSince
                        && web.available() && web.since() == p.webSince ? Outcome.SAVED : Outcome.DECLINED;
            } else if (p.since != p.offer.expected()) p.outcome = Outcome.DECLINED;
            else p.check(web);
        }
        return new Response(web, p.outcome == Outcome.WAITING ? p.offer : null, true);
    }

    public synchronized Snapshot resume(Resume request) {
        sync.checkIdentity(request.database());
        return clock.resume(request.webSince(), request.recordedUntil());
    }

    public synchronized Snapshot publish(String db, Publish request) {
        sync.checkIdentity(db);
        var web = clock.snapshot();
        validate(web, request.since(), request.now(), request.zone());
        return clock.adopt(request.webSince(), request.since());
    }
}
