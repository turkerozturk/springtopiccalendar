package com.turkerozturk.dtt.attachments;

import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamConstants;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipFile;

final class OfficeAttachmentPreview {
    private static final int MAX_XML = 2 * 1024 * 1024;
    private static final int MAX_WORD_TEXT = 65536;
    private static final int MAX_ROWS = 60;
    private static final int MAX_COLUMNS = 20;
    private static final int MAX_CELL_TEXT = 512;

    private OfficeAttachmentPreview() {}

    static AttachmentPreview.Text word(Path file) throws IOException {
        try (var zip = new ZipFile(file.toFile())) {
            return read(zip, "word/document.xml", reader -> {
                var text = new StringBuilder();
                while (reader.hasNext() && text.length() < MAX_WORD_TEXT) {
                    int event = reader.next();
                    if (event == XMLStreamConstants.START_ELEMENT && reader.getLocalName().equals("t")) {
                        text.append(reader.getElementText());
                    } else if (event == XMLStreamConstants.START_ELEMENT && reader.getLocalName().equals("tab")) {
                        text.append('\t');
                    } else if (event == XMLStreamConstants.END_ELEMENT && reader.getLocalName().equals("p")) {
                        text.append('\n');
                    }
                }
                return new AttachmentPreview.Text(text.substring(0, Math.min(text.length(), MAX_WORD_TEXT)),
                        text.length() >= MAX_WORD_TEXT);
            });
        }
    }

    static Grid excel(Path file) throws IOException {
        try (var zip = new ZipFile(file.toFile())) {
            List<String> strings = zip.getEntry("xl/sharedStrings.xml") == null
                    ? List.of() : read(zip, "xl/sharedStrings.xml", OfficeAttachmentPreview::sharedStrings);
            String sheet = zip.stream().map(java.util.zip.ZipEntry::getName)
                    .filter(name -> name.matches("xl/worksheets/sheet[0-9]+\\.xml"))
                    .min(java.util.Comparator.comparingInt(String::length).thenComparing(java.util.Comparator.naturalOrder()))
                    .orElseThrow(() -> new IOException("Workbook has no supported worksheet"));
            return read(zip, sheet, reader -> sheet(reader, strings));
        }
    }

    private static Grid sheet(XMLStreamReader reader, List<String> strings) throws XMLStreamException {
        var rows = new ArrayList<List<String>>();
        boolean clipped = false;
        while (reader.hasNext()) {
            if (reader.next() != XMLStreamConstants.START_ELEMENT || !reader.getLocalName().equals("row")) continue;
            if (rows.size() == MAX_ROWS) return new Grid(rows, true);
            var row = new ArrayList<String>(MAX_COLUMNS);
            while (reader.hasNext()) {
                int event = reader.next();
                if (event == XMLStreamConstants.END_ELEMENT && reader.getLocalName().equals("row")) break;
                if (event != XMLStreamConstants.START_ELEMENT || !reader.getLocalName().equals("c")) continue;

                int column = column(reader.getAttributeValue(null, "r"), row.size());
                String type = reader.getAttributeValue(null, "t");
                String value = cellValue(reader);
                if (column >= MAX_COLUMNS) {
                    clipped = true;
                    continue;
                }
                if ("s".equals(type)) {
                    try {
                        value = strings.get(Integer.parseInt(value));
                    } catch (NumberFormatException | IndexOutOfBoundsException invalid) {
                        value = "";
                    }
                } else if ("b".equals(type)) {
                    value = "1".equals(value) ? "TRUE" : "FALSE";
                }
                while (row.size() <= column) row.add("");
                clipped |= value.length() > MAX_CELL_TEXT;
                row.set(column, value.substring(0, Math.min(value.length(), MAX_CELL_TEXT)));
            }
            rows.add(row);
        }
        return new Grid(rows, clipped);
    }

    private static int column(String reference, int fallback) {
        if (reference == null) return fallback;
        int result = 0;
        for (int i = 0; i < reference.length(); i++) {
            char character = reference.charAt(i);
            if (character < 'A' || character > 'Z') break;
            result = result * 26 + character - 'A' + 1;
            if (result > MAX_COLUMNS) return MAX_COLUMNS;
        }
        return result == 0 ? fallback : result - 1;
    }

    private static List<String> sharedStrings(XMLStreamReader reader) throws XMLStreamException {
        var values = new ArrayList<String>();
        while (reader.hasNext()) {
            if (reader.next() == XMLStreamConstants.START_ELEMENT && reader.getLocalName().equals("si")) {
                values.add(readTextNodes(reader, "si"));
            }
        }
        return values;
    }

    private static String cellValue(XMLStreamReader reader) throws XMLStreamException {
        return readTextNodes(reader, "c");
    }

    private static String readTextNodes(XMLStreamReader reader, String element) throws XMLStreamException {
        var text = new StringBuilder();
        while (reader.hasNext()) {
            int event = reader.next();
            if (event == XMLStreamConstants.END_ELEMENT && reader.getLocalName().equals(element)) break;
            if (event == XMLStreamConstants.START_ELEMENT &&
                    (reader.getLocalName().equals("t") || reader.getLocalName().equals("v"))) {
                text.append(reader.getElementText());
            }
        }
        return text.toString();
    }

    private static <T> T read(ZipFile zip, String name, ReadXml<T> action) throws IOException {
        var entry = zip.getEntry(name);
        if (entry == null || entry.getSize() > MAX_XML) throw new IOException("Office preview part unavailable");
        try (var input = zip.getInputStream(entry)) {
            byte[] xml = input.readNBytes(MAX_XML + 1);
            if (xml.length > MAX_XML) throw new IOException("Office preview part too large");

            XMLInputFactory factory = XMLInputFactory.newFactory();
            factory.setProperty(XMLInputFactory.SUPPORT_DTD, false);
            factory.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
            var reader = factory.createXMLStreamReader(new ByteArrayInputStream(xml));
            try {
                return action.read(reader);
            } finally {
                reader.close();
            }
        } catch (XMLStreamException malformed) {
            throw new IOException("Office preview XML could not be read", malformed);
        }
    }

    private interface ReadXml<T> {
        T read(XMLStreamReader reader) throws XMLStreamException;
    }

    record Grid(List<List<String>> rows, boolean clipped) {}
}
