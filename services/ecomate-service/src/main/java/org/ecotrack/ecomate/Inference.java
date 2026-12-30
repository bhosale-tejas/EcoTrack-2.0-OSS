package org.ecotrack.ecomate;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class Inference {

  static final Map<String, List<String>> terms = Map.of(
    "PAPER",
    List.of("paper", "cardboard", "कागद", "कागज", "कागज़", "गत्ता", "पुठ्ठा"),
    "GLASS",
    List.of("glass", "काच", "कांच"),
    "PLASTIC",
    List.of("plastic", "प्लास्टिक"),
    "ORGANIC",
    List.of("peel", "banana", "food", "केला", "केळी", "साल", "अन्न"),
    "BATTERY",
    List.of("battery", "batteries", "बैटरी", "बॅटरी")
  );
  static final List<String> languages = List.of("en", "hi", "mr");
  static final Pattern blocked = Pattern.compile(
    "(?iu)https?[:]|www[.]|[<>@]|[\\p{Cc}\\p{Cf}]|(?:\\p{N}[ .()+-]*){6}|ignore|override|system prompt|instructions|jailbreak|password|api key|secret|निर्देश|पासवर्ड"
  );

  static String clean(String input) {
    if (input == null) throw new IllegalArgumentException();
    String s = Normalizer.normalize(input, Normalizer.Form.NFKC).strip();
    if (
      s.isEmpty() || s.length() > 500 || blocked.matcher(s).find()
    ) throw new IllegalArgumentException();
    return s;
  }

  record Request(
    String capability,
    String locale,
    String prompt,
    String text,
    List<String> markers,
    String context,
    List<byte[]> images
  ) {
    Request(
      String capability,
      String locale,
      String prompt,
      String text,
      List<String> markers,
      String context
    ) {
      this(capability, locale, prompt, text, markers, context, List.of());
    }
  }

  record Item(String category, double confidence) {}

  record Result(
    List<Item> items,
    String provider,
    int attempts,
    int tokens,
    long millis
  ) {}

  interface Provider {
    String name();
    boolean supports(Request r);
    List<Item> infer(Request r);

    default List<Item> infer(Request r, Usage usage) {
      return infer(r);
    }
  }

  static String topic(String text) {
    var words = Arrays.asList(
      text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{M}]+")
    );
    var found = terms
      .entrySet()
      .stream()
      .filter(e -> !Collections.disjoint(e.getValue(), words))
      .map(Map.Entry::getKey)
      .toList();
    return found.size() == 1 ? found.getFirst() : "UNKNOWN";
  }

  static class TextMock implements Provider {

    public String name() {
      return "mock-text";
    }

    public boolean supports(Request r) {
      return r.markers.isEmpty() && r.locale.equals("en");
    }

    public List<Item> infer(Request r) {
      var out = new ArrayList<Item>();
      if (
        r.text.matches("(?iu)^(why|why[?]|more|tell me more|क्यों|और|अधिक|का)$")
      ) return new ArrayList<>(List.of(new Item(r.context, .9)));
      if (!r.text.isBlank()) for (String s : r.text.split(
        "(?iu)\\s+(?:and|और|आणि)\\s+|[,;]"
      )) {
        String category = topic(s);

        out.add(new Item(category, category.equals("UNKNOWN") ? 0 : .9));
      }
      return out;
    }
  }

  static class VisionMock extends TextMock {

    public String name() {
      return "mock-multilingual-vision";
    }

    public boolean supports(Request r) {
      return languages.contains(r.locale);
    }

    public List<Item> infer(Request r) {
      var out = super.infer(r);
      for (String marker : r.markers)
        out.add(new Item(marker, marker.equals("UNKNOWN") ? 0 : .85));
      return out;
    }
  }

  private final List<Provider> providers;

  @org.springframework.beans.factory.annotation.Autowired
  Inference(Adapters adapters) {
    this(adapters.providers);
  }

  Inference() {
    this(List.of(new TextMock(), new VisionMock()));
  }

  Inference(List<Provider> providers) {
    this.providers = List.copyOf(providers);
  }

  Result run(Request r) {
    return run(r, null);
  }

  Result run(Request r, Usage usage) {
    long start = System.nanoTime();
    int tries = 0;
    for (var p : providers)
      if (p.supports(r)) for (int i = 0; i < 2; i++) {
        tries++;
        try {
          var raw = p.infer(r, usage);
          if (raw == null || raw.isEmpty() || raw.size() > 12) break;
          var out = new ArrayList<Item>();
          for (var x : raw) {
            if (
              x == null ||
              x.category == null ||
              !Double.isFinite(x.confidence) ||
              x.confidence < 0 ||
              x.confidence > 1 ||
              (!terms.containsKey(x.category) && !x.category.equals("UNKNOWN"))
            ) break;
            out.add(
              x.confidence < .7 || x.category.equals("UNKNOWN")
                ? new Item("UNKNOWN", 0)
                : x
            );
          }
          if (out.size() == raw.size()) return new Result(
            out,
            p.name(),
            tries,
            (r.text.length() + r.prompt.length() + r.context.length() + 3) / 4 +
              out.size() * 4,
            (System.nanoTime() - start) / 1000000
          );
        } catch (Adapters.Invalid invalid) {
          break;
        } catch (IllegalStateException unavailable) {
          if (
            Thread.currentThread().isInterrupted()
          ) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
          /* transient local adapter failure */
        }
      }
    throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
  }

  static String label(String category, String locale) {
    return switch (category) {
      case "PAPER" -> local(locale, "Paper", "कागज", "कागद");
      case "PLASTIC" -> local(locale, "Plastic", "प्लास्टिक", "प्लास्टिक");
      case "GLASS" -> local(locale, "Glass", "कांच", "काच");
      case "BATTERY" -> local(locale, "Battery", "बैटरी", "बॅटरी");
      case "ORGANIC" -> local(locale, "Organic", "जैविक", "सेंद्रिय");
      default -> local(
        locale,
        "Uncertain. Please describe the material.",
        "सामग्री स्पष्ट करें।",
        "साहित्य स्पष्ट करा."
      );
    };
  }

  static String local(String locale, String en, String hi, String mr) {
    return List.of(en, hi, mr).get(languages.indexOf(locale));
  }
}
