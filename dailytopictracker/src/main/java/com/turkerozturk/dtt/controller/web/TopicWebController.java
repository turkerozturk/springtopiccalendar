/*
 * This file is part of the DailyTopicTracker project.
 * Please refer to the project's README.md file for additional details.
 * https://github.com/turkerozturk/springtopiccalendar
 *
 * Copyright (c) 2025 Turker Ozturk
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/gpl-3.0.en.html>.
 */
package com.turkerozturk.dtt.controller.web;

import com.turkerozturk.dtt.attachments.AttachmentOwner;
import com.turkerozturk.dtt.attachments.AttachmentStorage;

import com.turkerozturk.dtt.component.AppTimeZoneProvider;
import com.turkerozturk.dtt.component.MarkdownService;
import com.turkerozturk.dtt.component.ParserRegistryLoader;
import com.turkerozturk.dtt.entity.Entry;
import com.turkerozturk.dtt.followup.EntryFollowups;
import jakarta.servlet.http.HttpSession;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.server.ResponseStatusException;
import com.turkerozturk.dtt.entity.Category;
import com.turkerozturk.dtt.entity.Topic;
import com.turkerozturk.dtt.service.AlarmSoundService;
import com.turkerozturk.dtt.service.CategoryService;
import com.turkerozturk.dtt.service.CategoryProfileService;
import com.turkerozturk.dtt.service.TopicDetailsService;
import com.turkerozturk.dtt.service.EntryContexts;
import com.turkerozturk.dtt.helper.ContextTopic;
import com.turkerozturk.dtt.game.MovePlan;
import com.turkerozturk.dtt.game.TopicMoves;
import com.turkerozturk.dtt.service.TopicListCriteria;
import com.turkerozturk.dtt.service.TopicListService;
import com.turkerozturk.dtt.service.TopicService;
import com.turkerozturk.dtt.service.TopicTagService;
import com.turkerozturk.dtt.helper.EntityIcons;
import com.turkerozturk.dtt.helper.CountdownSettings;
import org.springframework.transaction.annotation.Transactional;

import java.io.File;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;
import java.util.stream.Collectors;

@Controller
@RequestMapping("/topics")
public class TopicWebController {

    @Autowired
    private TopicService topicService;

    @Autowired
    private CategoryService categoryService;

    @Autowired
    private ParserRegistryLoader parserRegistryLoader;

    private final AppTimeZoneProvider timeZoneProvider;

    private final TopicDetailsService topicDetailsService;
    private final EntryContexts contexts;
    private final TopicMoves moves;
    private final MarkdownService markdownService;
    private final TopicListService topicListService;
    private final CategoryProfileService profileService;
    private final EntityIcons icons;
    private final AlarmSoundService alarmSounds;
    private final TopicTagService topicTags;
    private final EntryFollowups followups;
    private final AttachmentStorage attachments;

    public TopicWebController(AppTimeZoneProvider timeZoneProvider, TopicDetailsService topicDetailsService,
                              MarkdownService markdownService, TopicListService topicListService,
                              CategoryProfileService profileService, TopicTagService topicTags, EntityIcons icons,
                              AlarmSoundService alarmSounds, EntryFollowups followups, AttachmentStorage attachments,
                              TopicMoves moves, EntryContexts contexts) {
        this.contexts = contexts;
        this.moves = moves;
        this.timeZoneProvider = timeZoneProvider;
        this.topicDetailsService = topicDetailsService;
        this.markdownService = markdownService;
        this.topicListService = topicListService;
        this.profileService = profileService;
        this.icons = icons;
        this.alarmSounds = alarmSounds;
        this.followups = followups;
        this.topicTags = topicTags;
        this.attachments = attachments;
    }

    @GetMapping("/link-targets")
    @ResponseBody
    public List<TopicListService.LinkTarget> linkTargets(@RequestParam(required = false) List<Long> ids) {
        return topicListService.linkTargets(profileService.getActiveProfileId().orElse(null), ids);
    }

    @PostMapping("/{id}/weight")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateWeight(@PathVariable long id, @RequestParam int weight) {
        if (weight < -1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Weight must be at least -1");
        if (!topicService.updateWeight(id, weight)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Topic not found");
        }
    }

    @GetMapping("/{id}")
    public String showTopic(@PathVariable long id, @RequestParam(required = false) Long listCategoryId,
                            @RequestParam(defaultValue = "0") int contextPage,
                            @RequestParam(required = false) String listReturn,
                            @ModelAttribute("historyFilter") TopicHistoryFilter historyFilter, Model model) {
        var detail = topicDetailsService.findById(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        model.addAttribute("topic", detail);
        model.addAttribute("contextKind", ContextTopic.kind(detail.description()));
        model.addAttribute("contextMapsUrl", ContextTopic.mapsUrl(detail.description()));
        model.addAttribute("contextHistory", contexts.history(id, contextPage));
        model.addAttribute("move", moves.get(id));
        model.addAttribute("descriptionHtml", markdownService.render(detail.description()));
        long returnCategory = listCategoryId != null ? listCategoryId : detail.categoryId();
        String listPath = PageReturnPath.topicList(listReturn);
        model.addAttribute("listCategoryId", returnCategory);
        model.addAttribute("listReturn", listPath);
        model.addAttribute("topicDetailPath", historyFilter.returnPath(id, returnCategory, listPath));
        model.addAttribute("topicListPath", PageReturnPath.topicAnchor(
                listPath != null ? listPath : "/topics?categoryId=" + returnCategory, id));
        String error = historyFilter.validationMessage();
        model.addAttribute("historyFilterError", error);
        if (error == null && historyFilter.isActive()) {
            model.addAttribute("entryHistory",
                    topicDetailsService.findHistory(id, historyFilter.fromDate(), historyFilter.toDate(),
                            historyFilter.pageIndex()));
        }
        return "topics/topic-detail";
    }


    @GetMapping
    public String listTopics(@RequestParam(required = false) Long categoryId,
                             @ModelAttribute("criteria") TopicListCriteria criteria,
                             HttpServletRequest request, HttpServletResponse response, Model model) {
        var categories = categoryService.getAllCategories();
        long selectedCategoryId = categoryId != null ? categoryId : TopicListService.ALL_CATEGORIES;
        var activeProfile = profileService.getActiveProfile().orElse(null);
        if (activeProfile != null) {
            Set<Long> categoryIds = activeProfile.getCategories().stream().map(Category::getId).collect(Collectors.toSet());
            categories = categories.stream().filter(category -> categoryIds.contains(category.getId())).toList();
            model.addAttribute("activeCategoryProfileName", activeProfile.getName());
            model.addAttribute("categoryOutsideProfile",
                    selectedCategoryId != TopicListService.ALL_CATEGORIES && !categoryIds.contains(selectedCategoryId));
        }
        var topics = topicListService.browse(selectedCategoryId, criteria, activeProfile == null ? null : activeProfile.getId());
        String listReturn = criteria.path(selectedCategoryId, topics.getNumber());
        model.addAttribute("categories", categories);
        model.addAttribute("selectedCategoryId", selectedCategoryId);
        model.addAttribute("sortOptions", TopicListCriteria.Sort.values());
        model.addAttribute("topicsPage", topics);
        model.addAttribute("topicAttachmentCounts", attachments.counts(AttachmentOwner.TOPIC,
                topics.getContent().stream().map(TopicListService.TopicRow::id).toList()));
        model.addAttribute("listReturn", listReturn);
        model.addAttribute("previousPath", topics.hasPrevious() ? criteria.path(selectedCategoryId, topics.getNumber() - 1) : null);
        model.addAttribute("nextPath", topics.hasNext() ? criteria.path(selectedCategoryId, topics.getNumber() + 1) : null);

        response.addHeader("Vary", "HX-Request, HX-History-Restore-Request");
        if ("true".equals(request.getHeader("HX-Request"))
                && !"true".equals(request.getHeader("HX-History-Restore-Request"))) {
            response.setHeader("HX-Push-Url", request.getContextPath() + listReturn);
            return "topics/topic-list :: results";
        }
        return "topics/topic-list";
    }

    // Yeni topic oluşturma formu
    @GetMapping("/create")
    public String showCreateForm(HttpSession session,
                                 @RequestParam(required = false) String contextKind,
                                 @RequestParam(required = false) String listReturn,
                                 @RequestParam(required = false) String categoryReturn,
                                 @RequestParam(name="categoryId", required=false) Long categoryId,
                                 @RequestParam(name="returnPage", required=false) String returnPage,
                                 @RequestParam(name = "dateMillisYmd", required = false) Long dateMillisYmd,
                                 Model model) {


        // Yeni boş Topic nesnesi (formda doldurulacak)
        Topic topic = new Topic();
        if ("place".equals(contextKind) || "contact".equals(contextKind)) {
            topic.setDescription("#" + contextKind);
        }

        // Eğer bir categoryId gelmişse, bu ID'ye karşılık gelen Category'yi bulup topic’e set ediyoruz
        if (categoryId != null) {
            Category cat = categoryService.getCategoryById(categoryId).orElse(null);

                topic.setCategory(cat);

        }



        // Boş bir DTO
        model.addAttribute("topic", topic);

        // basla
        List<Entry> entries = topic.getActivities();
        if(!entries.isEmpty()) {
            Long firstDoneEntryDateMillisYmd = entries.stream()
                    .filter(e -> e.getStatus() == 1) // 1 = done
                    .map(Entry::getDateMillisYmd)
                    .min(Long::compareTo)
                    .orElse(null);

            if (firstDoneEntryDateMillisYmd != null) {
                LocalDate firstDoneEntryDate = Instant
                        .ofEpochMilli(firstDoneEntryDateMillisYmd)
                        .atZone(AppTimeZoneProvider.getZone())
                        .toLocalDate();
                model.addAttribute("firstDoneEntryDateMillisYmd",firstDoneEntryDateMillisYmd);
                model.addAttribute("firstDoneEntryDate",firstDoneEntryDate);
            }
        }
        // bitti


        ZoneId zoneId = timeZoneProvider.getZoneId();  // Hazır metodunuz
        model.addAttribute("zoneId", zoneId);
        long todayMillisYmd = LocalDate.now(zoneId).atStartOfDay(zoneId).toInstant().toEpochMilli();
        model.addAttribute("todayMillisYmd", todayMillisYmd);

        // Kategori seçimi için tüm kategorileri DTO olarak modele ekleyelim
        var categoryDTOList = categoryService.getAllCategories()
                .stream()
                .collect(Collectors.toList());
        model.addAttribute("categories", categoryDTOList);

        // pass returnPage back into the template
        model.addAttribute("returnPage", returnPage);
        model.addAttribute("dateMillisYmd", dateMillisYmd);

        List<String> imageFilePaths = collectImagePaths();
        model.addAttribute("imageFilePaths", imageFilePaths);

        model.addAttribute("availableParsers", parserRegistryLoader.getParserClassNames());

        String listPath = PageReturnPath.topicList(listReturn);
        if (listPath != null) {
            model.addAttribute("listReturn", listPath);
            model.addAttribute("topicListPath", topic.getId() == null ? listPath : PageReturnPath.topicAnchor(listPath, topic.getId()));
        }
        String categoryPath = PageReturnPath.categoryList(categoryReturn);
        if (categoryPath != null) {
            model.addAttribute("categoryReturn", categoryPath);
            model.addAttribute("topicListPath", categoryId == null ? categoryPath : PageReturnPath.categoryAnchor(categoryPath, categoryId));
        }
        model.addAttribute("move", MovePlan.empty());
        return "topics/topic-form"; // templates/topic-form.html
    }

    // Yeni topic kaydetme
    @PostMapping
    @Transactional
    public String saveTopic(@ModelAttribute("topic") Topic topic,
                            @ModelAttribute("move") MovePlan move,
                            @RequestParam(required = false) String countdownMinutes,
                            @RequestParam(required = false) String alarmSound,
                            @RequestParam(required = false) String tagLines,
                            @RequestParam(required = false) String iconKey,
                            @RequestParam(required = false) String listReturn,
                            @RequestParam(required = false) String categoryReturn,
                            @RequestParam(name="returnPage", required=false) String returnPage,
                            @RequestParam(required = false) Long dateMillisYmd
                            ) {
        String listPath = PageReturnPath.topicList(listReturn);
        String categoryPath = PageReturnPath.categoryList(categoryReturn);
        // Seçilen category'yi veritabanından bul
        var categoryId = topic.getCategory().getId();
        Category category = categoryService
                .getCategoryById(categoryId)
                .orElseThrow(() -> new RuntimeException("Category not found!"));

        // DTO -> Entity

        // Yukarıda category otomatik set ediyordu ama orada from() -> Category.from() diyordu;
        // projenizde o methodun nasıl çalıştığına bağlı olarak burada da set edebilirsiniz:
        topic.setCategory(category);

        // Kaydet
        topic.setCountdownSeconds(countdownMinutes == null || countdownMinutes.isBlank()
                ? null : CountdownSettings.parseMinutes(countdownMinutes));
        topic.setCountdownAlarmSound(alarmSounds.selection(null, alarmSound));
        topic.setIconKey(icons.selection(null, iconKey));
        Topic saved = topicService.saveTopic(topic);
        if (move.moveRevision() != null) moves.save(saved.getId(), move);
        topicTags.addTags(saved.getId(), topicTags.parseTags(tagLines));
        if (categoryPath != null) {
            return "redirect:" + PageReturnPath.categoryAnchor(categoryPath, categoryId);
        }

        if (listPath != null) {
            return "redirect:" + PageReturnPath.topicAnchor(listPath, topic.getId());
        }


        // Hangi sayfadan gelindiğini kontrol ediyoruz.
        if (returnPage != null) {
            switch (returnPage) {
                case "home":
                    return "redirect:/";
                case "topics":
                    //   return "redirect:/topics?categoryId=" + categoryId;
                case "pivottable":
                    return "redirect:/entry-filter/return?topicId=" + topic.getId();
                case "entries":
                    return "redirect:/entries?topicId=" + topic.getId();
                case "reporttable":
                    return "redirect:/reports/all";
                case "calorietracker":
                    return "redirect:/food?dateMillisYmd=" + dateMillisYmd;
                case "dayviewtracker":
                    return "redirect:/dayview?dateMillisYmd=" + dateMillisYmd;
                    // Eğer ileride farklı sayfalardan gelme ihtimali varsa
                default:
                    //   return "redirect:/" + returnPage + "?categoryId=" + categoryId;
            }
        }



        return "redirect:/topics?categoryId=" + categoryId;
    }

    // Mevcut topic'i düzenleme formu
    @GetMapping("/edit/{id}")
    public String showEditForm(@PathVariable Long id,
                               @RequestParam(required = false) String listReturn,
                               @RequestParam(name = "returnPage", required = false) String returnPage,
                               @RequestParam(name = "dateMillisYmd", required = false) Long dateMillisYmd,
                               Model model, HttpServletRequest request) {
        Topic topic = topicService
                .getTopicById(id)
                .orElseThrow(() -> new RuntimeException("Topic not found!"));



        // Tüm kategorileri çekip modele ekle
        var categoryDTOList = categoryService.getAllCategories()
                .stream()
                .collect(Collectors.toList());
        model.addAttribute("categories", categoryDTOList);

        model.addAttribute("topic", topic);
        model.addAttribute("topicTags", topicTags.tagsForTopic(id));
        model.addAttribute("move", moves.get(id));

        // basla
        List<Entry> entries = topic.getActivities();
        if(!entries.isEmpty()) {
            Long firstDoneEntryDateMillisYmd = entries.stream()
                    .filter(e -> e.getStatus() == 1) // 1 = done
                    .map(Entry::getDateMillisYmd)
                    .min(Long::compareTo)
                    .orElse(null);

            if (firstDoneEntryDateMillisYmd != null) {
                LocalDate firstDoneEntryDate = Instant
                        .ofEpochMilli(firstDoneEntryDateMillisYmd)
                        .atZone(AppTimeZoneProvider.getZone())
                        .toLocalDate();
                model.addAttribute("firstDoneEntryDateMillisYmd",firstDoneEntryDateMillisYmd);
                model.addAttribute("firstDoneEntryDate",firstDoneEntryDate);
            }
        }
        // bitti

        ZoneId zoneId = timeZoneProvider.getZoneId();  // Hazır metodunuz
        model.addAttribute("zoneId", zoneId);
        long todayMillisYmd = LocalDate.now(zoneId).atStartOfDay(zoneId).toInstant().toEpochMilli();
        model.addAttribute("todayMillisYmd", todayMillisYmd);

        List<String> imageFilePaths = collectImagePaths();
        model.addAttribute("imageFilePaths", imageFilePaths);

        model.addAttribute("availableParsers", parserRegistryLoader.getParserClassNames());
        model.addAttribute("returnPage", returnPage);

        model.addAttribute("dateMillisYmd", dateMillisYmd);
        //System.out.println("edit ********* " + dateMillisYmd);
        String location = PageReturnPath.topicEditLocation(returnPage, listReturn, id);
        if (location != null) {
            model.addAttribute("listReturn", listReturn);
            model.addAttribute("topicListPath", location);
        }
        String editPath = "/topics/edit/" + id;
        if (request.getQueryString() != null) editPath += "?" + request.getQueryString();
        model.addAttribute("topicEditBack", PageReturnPath.topicEditBack(editPath, id));
        return "topics/topic-form"; // Aynı formu kullanacağız
    }

    // Mevcut topic'i güncelleme
    @PostMapping("/update/{id}")
    @Transactional
    public String updateTopic(@PathVariable Long id,
                              @ModelAttribute("move") MovePlan move,
                              @RequestParam(required = false) String countdownMinutes,
                              @RequestParam(required = false) String alarmSound,
                              @RequestParam(required = false) String tagLines,
                              @RequestParam(required = false) String iconKey,
                              @RequestParam(required = false) String listReturn,
                              @RequestParam(name = "returnPage", required = false) String returnPage,
                              @ModelAttribute("topic") Topic topic,
                              Model model,
                              @RequestParam(required = false) Long dateMillisYmd) {
        String location = PageReturnPath.topicEditLocation(returnPage, listReturn, id);
        // Veritabanından topic bul
        Topic existingTopic = topicService
                .getTopicById(id)
                .orElseThrow(() -> new RuntimeException("Topic not found!"));

        // Topic bilgilerini güncelle
        existingTopic.setIconKey(icons.selection(existingTopic.getIconKey(), iconKey));
        existingTopic.setName(topic.getName());
        existingTopic.setDescription(topic.getDescription());


        // Kategori güncelle
        var categoryId = topic.getCategory().getId();
        Category category = categoryService
                .getCategoryById(categoryId)
                .orElseThrow(() -> new RuntimeException("Category not found!"));
        existingTopic.setCategory(category);

        existingTopic.setSomeTimeLater(topic.getSomeTimeLater());
        if (countdownMinutes != null) {
            existingTopic.setCountdownSeconds(countdownMinutes.isBlank() ? null : CountdownSettings.parseMinutes(countdownMinutes));
        }
        existingTopic.setCountdownAlarmSound(alarmSounds.selection(existingTopic.getCountdownAlarmSound(), alarmSound));
        existingTopic.setPinned(topic.isPinned());
        existingTopic.setWeight(topic.getWeight());

        existingTopic.setBaseDateMillisYmd(topic.getBaseDateMillisYmd());
        existingTopic.setEndDateMillisYmd(topic.getEndDateMillisYmd());


        existingTopic.setImageFileName(topic.getImageFileName());
        existingTopic.setDataClassName(topic.getDataClassName());

        existingTopic.setIntervalRule(topic.getIntervalRule());
        if (move.moveRevision() != null) moves.save(id, move);

        // If the topic is changed while updating an existing record, the variables of the old and new topic are recalculated.
        topicService.updateTopicStatus(existingTopic.getId());
        if (tagLines != null) {
            topicTags.replaceTags(id, topicTags.parseTags(tagLines));
        }
        if (location != null) {
            return "redirect:" + location;
        }


        model.addAttribute("returnPage", returnPage);
        model.addAttribute("dateMillisYmd", dateMillisYmd);

        // Hangi sayfadan gelindiğini kontrol ediyoruz.
        if (returnPage != null) {
            switch (returnPage) {
                case "home":
                    return "redirect:/";
                case "topics":
                    //   return "redirect:/topics?categoryId=" + categoryId;
                case "pivottable":
                    return "redirect:/entry-filter/return?topicId=" + topic.getId();
                case "entries":
                    return "redirect:/entries?topicId=" + topic.getId();
                case "reporttable":
                    return "redirect:/reports/all";
                case "index":
                    // anasayfadaki radar grafigin altindaki topic isimlerine tiklayarak gelmissek oraya donuyoruz.
                    return "redirect:/";
                case "calorietracker":
                    return "redirect:/food?dateMillisYmd=" + dateMillisYmd;
                case "dayviewtracker":
                    return "redirect:/dayview?dateMillisYmd=" + dateMillisYmd;
                // Eğer ileride farklı sayfalardan gelme ihtimali varsa
                default:
                    //   return "redirect:/" + returnPage + "?categoryId=" + categoryId;
            }
        }

        return "redirect:/topics?categoryId=" + categoryId;
    }

    // Topic silme
    @Transactional
    @RequestMapping(value = "/delete/{id}", method = {RequestMethod.GET, RequestMethod.POST})
    public String deleteTopic(@PathVariable Long id, @RequestParam(required = false) String listReturn,
                              RedirectAttributes redirectAttributes) {
        String listPath = PageReturnPath.topicList(listReturn);

        Topic topic = topicService.getTopicById(id).get(); // for redirection after delete
        var categoryId = topic.getCategory().getId(); // for redirection after delete

        try {
            String problem = followups.topicDeletionProblem(id);
            if (problem != null) throw new IllegalStateException(problem);
            topicService.deleteTopic(id);
        } catch (IllegalStateException ex) {
            redirectAttributes.addFlashAttribute("errorMessage", ex.getMessage());
        }
        if (listPath != null) {
            return "redirect:" + listPath;
        }
        return "redirect:/topics?categoryId=" + categoryId;
    }

    // codes below are related with topic images
    private static final String TOPIC_IMAGES_DIR = "topicimages";

    private static final List<String> SUPPORTED_EXTENSIONS = List.of(".jpg", ".jpeg", ".png", ".gif", ".svg");

    public void ensureTopicImagesDirectoryExists() {
        File dir = new File(TOPIC_IMAGES_DIR);
        if (!dir.exists()) {
            dir.mkdirs();
        }
    }

    public List<String> collectImagePaths() {
        ensureTopicImagesDirectoryExists();

        List<String> result = new ArrayList<>();
        result.add("/images/default.png");

        File baseDir = new File(TOPIC_IMAGES_DIR);
        collectRecursive(baseDir, result, baseDir.getAbsolutePath());

        // necessary to remove eduplicates
        result = new ArrayList<>(new LinkedHashSet<>(result));

        //Collections.sort(result.subList(1, result.size())); // default.png dışındakileri alfabetik sırala

        return result;
    }

    private void collectRecursive(File currentDir, List<String> result, String basePath) {
        File[] files = currentDir.listFiles();
        if (files == null) return;

        for (File file : files) {
            if (file.isDirectory()) {
                collectRecursive(file, result, basePath);
            } else if (isSupportedImage(file.getName())) {
                String relativePath = file.getAbsolutePath().substring(basePath.length()).replace(File.separatorChar, '/');
                if (relativePath.startsWith("/")) {
                    relativePath = relativePath.substring(1);
                }
                result.add("/topicimages/" + relativePath);
            }
        }


    }

    private boolean isSupportedImage(String name) {
        String lower = name.toLowerCase();
        return SUPPORTED_EXTENSIONS.stream().anyMatch(lower::endsWith);
    }





}
