package com.turkerozturk.dtt.exports;

import java.math.BigDecimal;
import java.util.regex.Pattern;

final class LoopExportFormat {
    private static final String MARKER = "### Loop Habit Tracker";
    private static final Pattern FREQUENCY = Pattern.compile("([1-9][0-9]{0,8}) per ([1-9][0-9]{0,8}) day\\(s\\)");

    private LoopExportFormat() {}

    static HabitSettings settings(String description) {
        int numerator = 1, denominator = 1, targetType = 0;
        double target = 0;
        String unit = "";
        boolean numeric = false, archived = false, inMetadata = false;
        for (String line : description.lines().toList()) {
            if (line.startsWith("## Merged topic")) break;
            if (line.equals(MARKER)) {
                inMetadata = true;
                continue;
            }
            if (!inMetadata) continue;
            if (!line.startsWith("- ")) break;
            if (line.startsWith("- Frequency: ")) {
                var match = FREQUENCY.matcher(line.substring("- Frequency: ".length()));
                if (match.matches()) {
                    numerator = Integer.parseInt(match.group(1));
                    denominator = Integer.parseInt(match.group(2));
                }
            } else if (line.startsWith("- Unit: ")) {
                unit = line.substring("- Unit: ".length());
                numeric = true;
            } else if (line.startsWith("- Target: ")) {
                String value = line.substring("- Target: ".length());
                targetType = value.startsWith("at most ") ? 1 : 0;
                String comparison = targetType == 1 ? "at most " : "at least ";
                if (value.startsWith(comparison)) {
                    try {
                        double amount = Double.parseDouble(value.substring(comparison.length()));
                        if (Double.isFinite(amount)) target = amount;
                    } catch (NumberFormatException ignored) {
                        // Keep the original text in the exported description.
                    }
                }
                numeric = true;
            } else if (line.equals("- Type: Numeric")) {
                numeric = true;
            } else if (line.equals("- Archived in Loop")) {
                archived = true;
            }
        }
        return new HabitSettings(numerator, denominator, numeric, targetType, target, unit, archived, inMetadata);
    }

    static Repetition repetition(int status, String note, HabitSettings settings) {
        if (settings.fromLoop() && status == 0) {
            int lastBreak = note.lastIndexOf("\n\n");
            String marker = lastBreak < 0 ? note : note.substring(lastBreak + 2);
            Integer restored = switch (marker) {
                case "Loop status: Skipped" -> 3;
                case "Loop status: Unknown" -> -1;
                case "Loop status: Not scheduled (automatic)" -> settings.numeric() ? null : 1;
                default -> null;
            };
            if (restored != null) return new Repetition(restored, lastBreak < 0 ? "" : note.substring(0, lastBreak));
        }
        if (!settings.numeric()) {
            int value = switch (status) {
                case 1 -> 2;
                case 2 -> 0;
                default -> -1;
            };
            return new Repetition(value, note);
        }

        int endOfLine = note.indexOf('\n');
        String firstLine = endOfLine < 0 ? note : note.substring(0, endOfLine);
        int value = -1;
        try {
            int amount = new BigDecimal(firstLine.strip().replace(',', '.')).movePointRight(3).intValueExact();
            // Loop reserves -1 for unknown and 3 for skipped. Retain the note when it cannot represent an amount.
            if (amount != -1 && amount != 3) {
                value = amount;
                note = endOfLine < 0 ? "" : note.substring(endOfLine + (note.startsWith("\n\n", endOfLine) ? 2 : 1));
            }
        } catch (NumberFormatException | ArithmeticException ignored) {
            // A plain-text note still has value on an unknown day.
        }
        if (status == 1 || status == 2) note = append(note, "DTT status: " + statusLabel(status));
        return new Repetition(value, note);
    }

    static String statusLabel(int status) {
        return switch (status) {
            case 1 -> "Done";
            case 2 -> "Warning";
            default -> "Not marked";
        };
    }

    static String append(String first, String second) {
        return first.isEmpty() ? second : first + "\n\n" + second;
    }

    record HabitSettings(int numerator, int denominator, boolean numeric, int targetType, double target,
                         String unit, boolean archived, boolean fromLoop) {}
    record Repetition(int value, String notes) {}
}
