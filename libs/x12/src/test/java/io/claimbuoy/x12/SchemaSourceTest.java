package io.claimbuoy.x12;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

class SchemaSourceTest {
  private static final Path SOURCES = Path.of("../../docs/licensing/schema-sources.md");
  private static final Pattern ROW =
      Pattern.compile(
          "\\| (\\S+) \\| (\\S+) \\| ([^|]+) \\| ([A-Z0-9-]+(?:, [A-Z0-9-]+)*) \\| (\\d[\\d, ]*) \\|");
  private static final List<String> WITHOUT_LENGTH = List.of("UNUSED", "UNMEASURED");
  private static final String NONE = "none printed";

  @ParameterizedTest
  @ValueSource(strings = {"837P", "835", "999", "277CA", "270", "271", "276", "277", "278"})
  void eachPositionHasAPublicPage(String pack) throws Exception {
    assertThat(positions(pack)).isEqualTo(rows(pack));
  }

  @Test
  void eachSourceHasAnAddressOfAPublicBody() throws Exception {
    String text = Files.readString(SOURCES);

    Set<String> keys = new TreeSet<>();
    ROW.matcher(text).results().forEach(row -> keys.addAll(List.of(row.group(4).split(", "))));
    assertThat(keys).contains("CMS-837P", "CMS-835", "CMS-ACK");
    for (String key : keys) {
      assertThat(text).containsPattern("\\| " + key + " \\| [^|]+ \\| https://\\S+ \\|");
      if (key.startsWith("CMS-")) {
        assertThat(text).containsPattern("\\| " + key + " \\| [^|]+ \\| https://www\\.cms\\.gov/");
      }
    }
  }

  private static Map<String, String> rows(String pack) throws Exception {
    Map<String, String> rows = new TreeMap<>();
    Matcher matcher = ROW.matcher(Files.readString(SOURCES));
    while (matcher.find()) {
      if (matcher.group(1).equals(pack)) {
        rows.put(matcher.group(2), matcher.group(3));
      }
    }
    return rows;
  }

  private static Map<String, String> positions(String pack) throws Exception {
    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    Element schema =
        factory
            .newDocumentBuilder()
            .parse(Path.of("src/main/resources/x12/005010", pack + ".xml").toFile())
            .getDocumentElement();
    Map<String, List<Element>> composites = new HashMap<>();
    for (Element type : children(schema, "compositeType")) {
      composites.put(type.getAttribute("name"), parts(type));
    }
    Map<String, String> segments = new TreeMap<>();
    for (Element type : children(schema, "segmentType")) {
      List<String> listed = new ArrayList<>();
      int at = 0;
      for (Element part : parts(type)) {
        String position = "%02d".formatted(++at);
        String name = part.getAttribute("type");
        if (part.getTagName().equals("composite")) {
          int component = 0;
          for (Element inner : composites.get(name)) {
            component++;
            if (!WITHOUT_LENGTH.contains(inner.getAttribute("type"))) {
              listed.add(position + "-" + component + " " + length(inner.getAttribute("type")));
            }
          }
        } else if (!WITHOUT_LENGTH.contains(name)) {
          listed.add(position + " " + length(name));
        }
      }
      segments.put(type.getAttribute("name"), listed.isEmpty() ? NONE : String.join(", ", listed));
    }
    return segments;
  }

  private static String length(String type) {
    return type.substring(type.indexOf('-') + 1);
  }

  private static List<Element> parts(Element type) {
    return children(children(type, "sequence").getFirst(), null);
  }

  private static List<Element> children(Element parent, String name) {
    List<Element> found = new ArrayList<>();
    for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
      if (node instanceof Element element && (name == null || element.getTagName().equals(name))) {
        found.add(element);
      }
    }
    return found;
  }
}
