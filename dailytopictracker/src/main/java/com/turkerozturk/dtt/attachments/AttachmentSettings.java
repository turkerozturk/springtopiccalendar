package com.turkerozturk.dtt.attachments;

import com.turkerozturk.dtt.helper.SettingHelper;
import com.turkerozturk.dtt.service.SettingService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;

@Component
@RequiredArgsConstructor
public class AttachmentSettings {
    private static final String DIRECTORY = "attachments.directory";
    private static final String LIMIT = "attachments.maxFileMiB";
    private static final int DEFAULT_MIB = 9;
    public static final int MAX_MIB = 100;

    private final SettingHelper settings;
    private final SettingService writer;

    // Independent of topic/entry attachments and their multipart upload constraints.
    private static final String TRANSFER = "transfer.maxFileMiB";
    public static final int MAX_TRANSFER_MIB = 1024;

    public int transferMiB() {
        int value = settings.getInt(TRANSFER, 100);
        return value >= 1 && value <= MAX_TRANSFER_MIB ? value : 100;
    }

    @Transactional
    public void setTransferMiB(int value) {
        if (value < 1 || value > MAX_TRANSFER_MIB) throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        writer.setValue(TRANSFER, Integer.toString(value));
    }

    public String directory() {
        return settings.get(DIRECTORY, "attachments");
    }

    public int limitMiB() {
        int configured = settings.getInt(LIMIT, DEFAULT_MIB);
        return configured < 1 || configured > MAX_MIB ? DEFAULT_MIB : configured;
    }

    @Transactional
    public void save(String directory, int limitMiB) {
        if (directory.isBlank()) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Enter a storage directory");
        if (limitMiB < 1 || limitMiB > MAX_MIB) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a limit from 1 to 100 MiB");
        }
        try {
            var path = Files.createDirectories(Path.of(directory.strip()).toAbsolutePath().normalize());
            if (!Files.isWritable(path)) throw new IOException("Directory is not writable");
        } catch (IOException | InvalidPathException failure) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a writable storage directory");
        }
        writer.setValue(DIRECTORY, directory.strip());
        writer.setValue(LIMIT, Integer.toString(limitMiB));
    }
}
