package com.turkerozturk.dtt.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.UnsupportedAudioFileException;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@Service
public class AlarmSoundService {
    public static final String DEFAULT_SOUND = "default.wav";
    private static final long MAX_BYTES = 8L * 1024 * 1024;
    private static final Pattern KEY = Pattern.compile("[a-z0-9][a-z0-9_-]{0,79}\\.(wav|mp3|ogg)");
    private final Path directory;

    public AlarmSoundService(@Value("${dtt.alarm.sound-directory:alarm-sounds}") String directory) {
        this.directory = Path.of(directory).toAbsolutePath().normalize();
    }

    public List<String> library() throws IOException {
        if (!Files.isDirectory(directory)) return List.of();
        try (var files = Files.list(directory)) {
            return files.filter(path -> Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
                    .map(path -> path.getFileName().toString()).filter(AlarmSoundService::uploadedKey)
                    .sorted().toList();
        }
    }

    public String selection(String previous, String requested) {
        if (requested == null) return previous;
        if (requested.isEmpty() || DEFAULT_SOUND.equals(requested)) return null;
        if (!requested.equals(previous) && existingUpload(requested) == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Select an uploaded alarm sound");
        }
        return requested;
    }

    public Clip clip(String key) {
        if (DEFAULT_SOUND.equals(key)) {
            return new Clip(new ClassPathResource("audio/default-countdown.wav"), MediaType.parseMediaType("audio/wav"));
        }
        Path path = existingUpload(key);
        if (path == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        MediaType mediaType = switch (extension(key)) {
            case "wav" -> MediaType.parseMediaType("audio/wav");
            case "mp3" -> MediaType.parseMediaType("audio/mpeg");
            case "ogg" -> MediaType.parseMediaType("audio/ogg");
            default -> throw new IllegalStateException("Unsupported filename");
        };
        return new Clip(new FileSystemResource(path), mediaType);
    }

    public String upload(MultipartFile file) throws IOException {
        if (file.isEmpty() || file.getSize() > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose an audio file up to 8 MiB");
        }
        String key = uploadKey(file.getOriginalFilename());
        Files.createDirectories(directory);
        Path temp = Files.createTempFile(directory, ".upload-", ".tmp");
        try {
            file.transferTo(temp);
            if (!validClip(temp, extension(key))) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Use a PCM WAV, MP3, or Ogg Vorbis/Opus file");
            }
            Files.move(temp, directory.resolve(key));
            return key;
        } catch (FileAlreadyExistsException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "A sound with this name already exists. Rename the file and try again.");
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static String uploadKey(String original) {
        String filename = original == null ? "" : original.replace('\\', '/');
        filename = filename.substring(filename.lastIndexOf('/') + 1).toLowerCase(Locale.ROOT);
        int dot = filename.lastIndexOf('.');
        if (dot > 0) {
            String base = Normalizer.normalize(filename.substring(0, dot), Normalizer.Form.NFD)
                    .replaceAll("\\p{M}+", "").replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
            if (base.isEmpty()) base = "sound";
            String key = base.substring(0, Math.min(base.length(), 80)) + filename.substring(dot);
            if (uploadedKey(key)) return key;
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Choose a WAV, MP3, or Ogg file. The name default.wav is reserved.");
    }

    private static boolean uploadedKey(String key) {
        return key != null && !DEFAULT_SOUND.equals(key) && KEY.matcher(key).matches();
    }

    private Path existingUpload(String key) {
        if (!uploadedKey(key)) return null;
        Path path = directory.resolve(key);
        return Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) ? path : null;
    }

    private static String extension(String key) {
        return key.substring(key.lastIndexOf('.') + 1);
    }

    private static boolean validClip(Path file, String format) throws IOException {
        if ("wav".equals(format)) {
            try {
                var info = AudioSystem.getAudioFileFormat(file.toFile());
                var encoding = info.getFormat().getEncoding();
                return javax.sound.sampled.AudioFileFormat.Type.WAVE.equals(info.getType())
                        && info.getFrameLength() > 0 && (AudioFormat.Encoding.PCM_SIGNED.equals(encoding)
                        || AudioFormat.Encoding.PCM_UNSIGNED.equals(encoding));
            } catch (UnsupportedAudioFileException invalid) {
                return false;
            }
        }
        try (var source = new RandomAccessFile(file.toFile(), "r")) {
            if (source.length() < 32) return false;
            byte[] header = new byte[10];
            source.readFully(header);
            if ("mp3".equals(format)) {
                long offset = 0;
                if (header[0] == 'I' && header[1] == 'D' && header[2] == '3') {
                    for (int i = 6; i < 10; i++) {
                        if (header[i] < 0) return false;
                        offset = offset * 128 + header[i];
                    }
                    offset += 10;
                    if (header[3] == 4 && (header[5] & 16) != 0) offset += 10;
                }
                if (offset + 4 > source.length()) return false;
                source.seek(offset);
                int frame = source.readInt();
                int bitrate = (frame >>> 12) & 15;
                return (frame & 0xffe00000) == 0xffe00000 && ((frame >>> 19) & 3) != 1
                        && ((frame >>> 17) & 3) == 1 && bitrate != 15 && ((frame >>> 10) & 3) != 3;
            }
            if (header[0] != 'O' || header[1] != 'g' || header[2] != 'g' || header[3] != 'S') return false;
            source.seek(26);
            int offset = 27 + source.readUnsignedByte();
            if (offset + 8 > source.length()) return false;
            source.seek(offset);
            long marker = source.readLong();
            return marker == 0x4f70757348656164L || (marker >>> 8) == 0x01766f72626973L;
        }
    }

    public record Clip(Resource resource, MediaType mediaType) {}
}
