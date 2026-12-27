package com.turkerozturk.dtt.service;

import com.turkerozturk.dtt.component.HumanConfig;
import com.turkerozturk.dtt.entity.Category;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.entity.Note;
import com.turkerozturk.dtt.entity.Topic;
import com.turkerozturk.dtt.helper.SettingHelper;
import com.turkerozturk.dtt.helper.usda.NutrientRequirementService;
import com.turkerozturk.dtt.repository.EntryRepository;
import com.turkerozturk.dtt.repository.TopicRepository;
import com.turkerozturk.dtt.service.FoodService.PlanRow;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import java.util.List;
import java.util.Optional;
import java.lang.reflect.Proxy;

import static org.junit.jupiter.api.Assertions.*;
import static org.assertj.core.api.Assertions.assertThat;

class FoodPlanTest {
    private static final long DAY = 1798318800000L;
    private List<Topic> foods = List.of();
    private List<Entry> actual;
    private FoodService service;

    @BeforeEach
    void setup() {
        // Allow only report reads. A write, or reading the day's food entries during planning, fails the test.
        var loader = getClass().getClassLoader();
        var topics = (TopicRepository) Proxy.newProxyInstance(loader, new Class<?>[]{TopicRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findFoodTopics", "findAllById" -> foods;
                    case "findFirstByDescriptionContaining" -> Optional.empty();
                    case "findActivityTopicsRaw" -> List.of();
                    default -> throw new AssertionError(method);
                });
        var entries = (EntryRepository) Proxy.newProxyInstance(loader, new Class<?>[]{EntryRepository.class},
                (proxy, method, args) -> {
                    assertEquals("findEntriesByADayForSelectedTopics", method.getName());
                    assertEquals(DAY, args[0]);
                    if (List.of().equals(args[1])) return List.of();
                    assertNotNull(actual);
                    assertEquals(List.of(1L, 2L), args[1]);
                    return actual;
                });
        var settings = new SettingHelper(null, null) {
            @Override public String get(String key, String fallback) { return fallback; }
        };
        service = new FoodService(settings, new NutrientRequirementService(), new SleepService(topics, entries),
                new NutritionService(new HumanConfig(settings), topics, entries), null, topics, entries);
        ReflectionTestUtils.setField(service, "appLocale", "tr");
        ReflectionTestUtils.setField(service, "ageProp", 30);
    }

    private Topic topic(long id, String description) {
        var food = new Topic();
        food.setId(id);
        food.setName("Food " + id);
        food.setDescription(description);
        var category = new Category();
        category.setId(12L);
        category.setName("Pantry");
        food.setCategory(category);
        return food;
    }

    private Entry actual(Topic topic, String portion, int status) {
        var entry = new Entry();
        entry.setTopic(topic);
        entry.setId(100 + topic.getId());
        entry.setStatus(status);
        var note = new Note();
        note.setContent(portion + "\nMore notes");
        entry.setNote(note);
        return entry;
    }

    @Test
    void usesTheSameCalculationAsRealEntriesWithoutWritingOrReadingActualFoodAmounts() {
        var first = topic(1, "#food\nkcal 100\nprotein 10\nfat-saturated 1,8\n\nkcal 900");
        var second = topic(2, "#food\n200\n5\n3\n4\n0.2\n0.05\n1\n2");
        foods = List.of(first, second);
        var plan = service.plan(DAY, List.of(new PlanRow(1, "a40 + b50", 0), new PlanRow(2, "c2x30", 1)));
        assertTrue(plan.getItems().stream().allMatch(row -> row.getEntryId() == null));
        assertEquals(3, plan.getMeals().size());
        var totals = plan.getFsd();
        assertEquals(150, totals.getTotalGram(), 1e-8);
        assertEquals(210, totals.getTotalKcal(), 1e-8);
        assertEquals(90, totals.getTotalKcalByStatus0(), 1e-8);
        assertEquals(120, totals.getTotalKcalByStatus1(), 1e-8);
        assertEquals(2.22, totals.getTotalGramFatSaturated(), 1e-8);
        assertEquals(210 - totals.getHumanBody().getTdee(), totals.getTotalKcalDiff(), 1e-8);

        actual = List.of(actual(first, "a40+b50", 0), actual(second, "c2x30", 1));
        var report = service.getDailyFoodSummary(DAY);
        assertThat(report.getFsd()).usingRecursiveComparison().isEqualTo(totals);
        assertThat(report.getMeals()).usingRecursiveComparison().isEqualTo(plan.getMeals());
        assertEquals(102L, report.getItems().get(0).getEntryId());
    }

    @Test
    void rejectsMalformedPortionsInsteadOfUsingTheLegacyFallback() {
        for (String portion : List.of("0", "1+", "a-1", "x", "10g", "1x", "a20++2", "1x0", "1000001", "1e7")) {
            assertThrows(ResponseStatusException.class, () -> service.plan(DAY, List.of(new PlanRow(1, portion, 1))));
        }
        var valid = new PlanRow(1, "a0,5", 2);
        assertThrows(ResponseStatusException.class, () -> service.plan(DAY, List.of(valid, valid)));
        assertThrows(ResponseStatusException.class, () -> service.plan(DAY, List.of(new PlanRow(1, "20", 3))));
        assertThrows(ResponseStatusException.class, () -> service.plan(DAY, List.of(valid)));
        foods = List.of(topic(1, "#foodie\n123"));
        assertThrows(ResponseStatusException.class, () -> service.plan(DAY, List.of(valid)));
    }

    @Test
    void emptyDayKeepsPreviousReportSemantics() {
        assertEquals(0, service.getDailyFoodSummary(DAY).getFsd().getTotalKcalDiff(), 1e-8);
        assertTrue(service.plan(DAY, List.of()).getItems().isEmpty());
    }
}
