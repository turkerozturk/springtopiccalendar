package com.turkerozturk.dtt.game;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.helper.DateDisplay;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.LocalDate;

@Controller
@RequestMapping("/game")
@RequiredArgsConstructor
public class DailyGameController {
    private final DailyGameService game;
    private final DateDisplay dateDisplay;

    @GetMapping
    public String board(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
                        @RequestParam(defaultValue = "false") boolean small, Model model) {
        LocalDate today = LocalDate.now(AppTimeZoneProvider.getZone());
        LocalDate selected = day == null ? today : day;
        validate(selected);
        model.addAttribute("day", selected);
        model.addAttribute("dayLabel", dateDisplay.format(selected));
        model.addAttribute("small", small);
        model.addAttribute("board", game.board(selected));
        return "game/daily-game";
    }

    @PostMapping
    public String play(@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate day,
                       @RequestParam DailyGameService.Action action, @RequestParam(required = false) Long topicId,
                       @RequestParam(defaultValue = "false") boolean small, RedirectAttributes redirect) {
        validate(day);
        redirect.addAttribute("day", day.toString());
        redirect.addFlashAttribute("feedback", game.act(day, action, topicId, small));
        return "redirect:/game";
    }

    private static void validate(LocalDate day) {
        if (day.getYear() < 1 || day.getYear() > 9999) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a date between years 1 and 9999");
        }
    }
}
