package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.mobile.MobileSync;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
@RequiredArgsConstructor
public class TransferPageController {
    private final MobileSync sync;

    @GetMapping("/transfer")
    public String page(Model model) {
        model.addAttribute("transferDatabase", sync.identity());
        return "transfer";
    }
}
