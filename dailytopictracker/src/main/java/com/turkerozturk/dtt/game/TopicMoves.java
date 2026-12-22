package com.turkerozturk.dtt.game;

import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.util.Objects;

@Service
@RequiredArgsConstructor
public class TopicMoves {
    private final JdbcTemplate db;
    public MovePlan blank() { return MovePlan.empty(); }
    public MovePlan.Purpose[] purposes() { return MovePlan.Purpose.values(); }
    public MovePlan.Place[] places() { return MovePlan.Place.values(); }
    public MovePlan.Energy[] energies() { return MovePlan.Energy.values(); }
    static final String COLUMNS = """
            t.move_purpose, t.move_minimum, t.move_usual, t.move_energy, t.move_place,
            t.move_from, t.move_until, t.next_step, t.move_revision
            """;

    public MovePlan get(long id) {
        return db.query("SELECT " + COLUMNS + " FROM topics t WHERE id=?", (r, i) -> MovePlan.read(r), id)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @Transactional
    public MovePlan save(long id, MovePlan plan) {
        plan.validate();
        if (get(id).equals(plan)) return plan;
        int changed = db.update("""
                UPDATE topics SET move_purpose=?, move_minimum=?, move_usual=?, move_energy=?, move_place=?,
                  move_from=?, move_until=?, next_step=?, move_revision=max(move_revision+1,?)
                WHERE id=? AND move_revision=?
                """, plan.purpose().name(), plan.minMinutes(), plan.usualMinutes(), plan.energy().name(),
                plan.place().name(), plan.availableFrom(), plan.availableUntil(), plan.nextStep(),
                System.currentTimeMillis(), id, plan.moveRevision());
        if (changed != 1) throw stale();
        return get(id);
    }

    @Transactional
    public void setStep(long id, Long revision, String step) {
        String value = MovePlan.checkedStep(step);
        var current = get(id);
        if (!Objects.equals(current.moveRevision(), revision)) throw stale();
        if (current.nextStep().equals(value)) return;
        if (db.update("""
                UPDATE topics SET next_step=?, move_revision=max(move_revision+1,?)
                WHERE id=? AND move_revision=?
                """, value, System.currentTimeMillis(), id, revision) != 1) throw stale();
    }

    private static ResponseStatusException stale() {
        return new ResponseStatusException(HttpStatus.CONFLICT, "This plan changed. Reload before editing the next step.");
    }
}
