package com.turkerozturk.dtt.voice;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;

record PiperVoiceModel(Path path, Path config, FileTime modelModified, long modelSize,
                       FileTime configModified, long configSize) {
    static PiperVoiceModel read(Path path) throws IOException {
        Path model = path.toAbsolutePath().normalize();
        Path config = model.resolveSibling(model.getFileName() + ".json");
        var modelAttributes = Files.readAttributes(model, BasicFileAttributes.class);
        var configAttributes = Files.readAttributes(config, BasicFileAttributes.class);
        if (!modelAttributes.isRegularFile() || !configAttributes.isRegularFile()) {
            throw new IOException("Missing Piper voice or configuration");
        }
        return new PiperVoiceModel(model, config, modelAttributes.lastModifiedTime(), modelAttributes.size(),
                configAttributes.lastModifiedTime(), configAttributes.size());
    }
}
