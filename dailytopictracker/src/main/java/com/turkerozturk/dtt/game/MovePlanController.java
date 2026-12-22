package com.turkerozturk.dtt.game;

import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/topics/{id}/move")
@RequiredArgsConstructor
public class MovePlanController {
    private final TopicMoves moves;

    @GetMapping
    public MovePlan get(@PathVariable long id) {
        return moves.get(id);
    }

    @PostMapping
    public MovePlan save(@PathVariable long id, @ModelAttribute MovePlan plan) {
        return moves.save(id, plan);
    }
}
