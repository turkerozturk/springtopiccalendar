package com.turkerozturk.dtt.controller;

import com.turkerozturk.dtt.mobile.MobileSync;
import lombok.RequiredArgsConstructor;
import com.turkerozturk.dtt.attachments.AttachmentSettings;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

@Controller
@RequiredArgsConstructor
public class TransferPageController {
    private final MobileSync sync;

    private final AttachmentSettings settings;

    @PostMapping("/transfer/limit")
    @ResponseBody
    public int limit(@RequestHeader("X-DTT-Database") String database, @RequestParam int mib) {
        sync.checkIdentity(database);
        settings.setTransferMiB(mib);
        return mib;
    }

    @GetMapping("/transfer")
    public String page(Model model) {
        model.addAttribute("transferDatabase", sync.identity());
        model.addAttribute("transferLimit", settings.transferMiB());
        return "transfer";
    }
}
