package com.turkerozturk.dtt.component;

import com.vladsch.flexmark.html.HtmlRenderer;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.ast.Node;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Attribute;
import org.jsoup.nodes.Element;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

import org.jsoup.Jsoup;
import org.jsoup.safety.Safelist;

@Component
public class MarkdownService {
    private static final Pattern INTERNAL_ENTRY_LINK = Pattern.compile("/(?:topics|entries/edit)/[0-9]+");
    private static final Safelist SAFE_MARKDOWN = new Safelist(Safelist.basicWithImages()) {
        @Override
        public boolean isSafeAttribute(String tag, Element element, Attribute attribute) {
            if ("a".equals(tag) && "href".equals(attribute.getKey())
                    && INTERNAL_ENTRY_LINK.matcher(attribute.getValue()).matches()) {
                return true;
            }
            return super.isSafeAttribute(tag, element, attribute);
        }
    }.addAttributes("a", "target", "rel");

    private final Parser parser;
    private final HtmlRenderer renderer;

    public MarkdownService() {
        this.parser = Parser.builder().build();
        this.renderer = HtmlRenderer.builder().build();
    }

    private final HtmlRenderer noteRenderer = HtmlRenderer.builder()
            .softBreak("<br />\n").build();

    public String renderNote(String markdown) { return render(markdown, noteRenderer); }

    public String render(String markdown) { return render(markdown, renderer); }

    private String render(String markdown, HtmlRenderer renderer) {
        if (markdown == null || markdown.isBlank()) return "";

        // Markdown -> HTML
        Node document = parser.parse(markdown);
        String unsafeHtml = renderer.render(document);

        // linklere target="_blank" ekle
        Document jsoupDoc = Jsoup.parse(unsafeHtml);
        // zaten markdownda target blank eklemek olsa da pek konforlu degil, yorumlarda a href olarak eklenmesi tavsiye ediliyor.
        // biz de hic markdownla ugrasmadan, ciktiyi verirken target blank ekliyoruz ve cok guzel bir cozum oldu.
        jsoupDoc.select("a[href]").forEach(a -> a.attr("target", "_blank"));

        // HTML'i temizle (XSS korumasi)
        String safeHtml = Jsoup.clean(jsoupDoc.body().html(), SAFE_MARKDOWN); // güvenlik için rel de eklenebilir


        return safeHtml;

    }
}

