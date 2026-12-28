package com.turkerozturk.dtt.commands;

import com.turkerozturk.dtt.helper.FoodParser;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static com.turkerozturk.dtt.commands.CommandValues.calculate;
import static org.junit.jupiter.api.Assertions.*;

class CommandValuesTest {
    @Test
    void repeatedFoodAndCorrectionsRemainReadable() {
        var parsed = new CommandParser().parse("\"Lahana b50x2\" \"Lahana 10\" \"Lahana -5\".", LocalDate.now());
        assertTrue(parsed.problems().isEmpty());
        var change = calculate(true, "a20", parsed.lines().get(0).topics().get(0).note());
        assertEquals("125", change.grams());
        assertEquals("a20+b50x2+5\r\nnotes", change.update("a20\r\nnotes"));
        assertEquals(100d, FoodParser.extractMealGrams(change.after()).get('b'));
        assertEquals("a20+b90", calculate(true, change.after(), "-15").after());
        assertEquals("0", calculate(true, change.after(), "-125").after());
    }

    @Test
    void rejectsInvalidFoodAndPreservesComments() {
        assertThrows(IllegalArgumentException.class, () -> calculate(true, "30", "-31"));
        assertThrows(IllegalArgumentException.class, () -> calculate(true, "30 g", "2"));
        assertThrows(IllegalArgumentException.class, () -> calculate(true, "20", "b2x"));
        assertEquals("a10\nnote", calculate(true, "note", "a10").update("note"));
    }

    @Test
    void exactDecimalSumsLeaveOtherNotesAlone() {
        assertEquals("0.3\nok", calculate(false, "1.1", "0,2\n-1").update("1.1\nok"));
        assertNull(calculate(false, "text", "1"));
        assertNull(calculate(false, "10", "notes"));
        assertEquals("-10", calculate(false, "", "-10").after());
    }
}
