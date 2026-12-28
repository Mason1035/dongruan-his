package cn.dongruan.his;

import java.text.Normalizer;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/** Small local index: exact service aliases plus BM25 over Chinese bigrams and Latin words. */
final class RagSearch {
    record Document(String kind, long id, int revision, String title, String keywords, String body,
                    boolean allowModel) {}
    record Reference(String title, String source, int revision, int section, String excerpt) {}
    record Passage(Document document, int section, String text) {
        Reference citation() {
            return new Reference(document.title, document.kind, document.revision, section, text);
        }
        HelpDesk.Article article() { return new HelpDesk.Article(document.title, "", text); }
    }
    private record Indexed(Passage passage, String title, String body, List<String> aliases,
                           Map<String,Integer> terms, int size) {}
    private record Match(Passage passage, double score, boolean exact) {}
    private static final Pattern TERM = Pattern.compile("[\\p{IsHan}]+|[a-z0-9]+");
    private static final Pattern STOP = Pattern.compile(
            "请问|请教|帮我|一下|如何|什么|怎么|可以|哪里|在哪|时候|是否|哪个|这里|需要|这个|怎么办|多少|我想|我要|请帮|问题");
    private static final Pattern SPLIT = Pattern.compile("[\\s,，、|；;]+");
    private final List<Document> documents;
    private final List<Indexed> entries = new ArrayList<>();
    private final Map<String,Integer> frequencies = new HashMap<>();
    private final double average;

    RagSearch(List<Document> documents) {
        this.documents = List.copyOf(documents);
        int total = 0;
        for (Document doc : documents) {
            int part = 0;
            List<String> aliases = SPLIT.splitAsStream(normalize(doc.keywords))
                    .filter(t -> t.length() >= 2).distinct().toList();
            for (String paragraph : split(doc.body)) {
                List<String> terms = words(doc.title + " " + paragraph);
                Map<String,Integer> counts = terms.stream().collect(Collectors.toMap(t->t, t->1, Integer::sum));
                counts.keySet().forEach(t -> frequencies.merge(t, 1, Integer::sum));
                entries.add(new Indexed(new Passage(doc, ++part, paragraph), normalize(doc.title), normalize(paragraph),
                            aliases, counts, terms.size()));
                total += terms.size();
            }
        }
        average = Math.max(1.0, total / (double)Math.max(1, entries.size()));
    }

    // Isolated evaluation index. The patient-facing cache never receives an unpublished draft.
    RagSearch withDraft(Document draft) {
        var entries = new ArrayList<Document>();
        entries.add(draft);
        for (var document : documents)
            if (!document.kind().equals(draft.kind()) || document.id() != draft.id()) entries.add(document);
        return new RagSearch(entries);
    }

    boolean matches(List<Document> current) { return documents.equals(current); }

    private static String normalize(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).strip();
    }

    static List<String> split(String text) {
        List<String> parts = new ArrayList<>();
        for (String paragraph : text.strip().split("\\R+")) {
            String tail = paragraph.strip();
            while (tail.length() > 320) {
                int cut = Math.max(tail.lastIndexOf('。', 319), tail.lastIndexOf('！', 319)) + 1;
                if (cut < 100) cut = Character.isLowSurrogate(tail.charAt(320)) ? 319 : 320;
                parts.add(tail.substring(0, cut));
                tail = tail.substring(cut).strip();
            }
            if (!tail.isBlank()) parts.add(tail);
        }
        return parts;
    }

    private static List<String> words(String s) {
        List<String> terms = new ArrayList<>();
        var matcher = TERM.matcher(STOP.matcher(normalize(s)).replaceAll(" "));
        while (matcher.find()) {
            String word = matcher.group();
            if (word.charAt(0) < 128) {
                if (word.length() > 1) terms.add(word);
            } else {
                for (int i = 0; i + 2 <= word.length(); i++) terms.add(word.substring(i, i + 2));
            }
        }
        return terms;
    }

    private Match score(Indexed index, String query, Set<String> terms) {
        double bm = 0;
        int present = 0;
        for (String term : terms) {
            int tf = index.terms.getOrDefault(term, 0);
            if (tf == 0) continue;
            present++;
            int df = frequencies.get(term);
            double idf = Math.log(1 + (entries.size() - df + 0.5) / (df + 0.5));
            bm += idf * (tf * 2.2) / (tf + 1.2 * (0.25 + 0.75 * index.size / average));
        }
        int exact = 0, phrase = 0;
        for (String alias : index.aliases) {
            if (!query.contains(alias)) continue;
            exact += Math.min(64, alias.length() * alias.length());
            if (index.body.contains(alias)) phrase = Math.max(phrase, alias.length());
        }
        if (index.title.length() > 1 && query.contains(index.title)) exact += 24;
        // A single accidental word in the body is insufficient evidence.
        if (exact == 0 && (present < 2 || present * 2 < terms.size())) return null;
        double bonus = exact == 0 ? 0 : switch(index.passage.document.kind) {
            case "院内知识库", "服务文档" -> 24;
            default -> 0;
        };
        // Title and aliases are shared across sections. A hard BM25 cutoff made
        // high-IDF matches tie with a boilerplate preface after the index grew.
        // Smooth saturation retains ordering and rewards the actual quoted text.
        double relevance = 21 * bm / (21 + bm) + Math.min(8, phrase);
        return new Match(index.passage, exact * 6 + bonus + relevance, exact > 0);
    }

    List<Passage> retrieve(String input, int topK) {
        String query = normalize(input);
        Set<String> terms = new LinkedHashSet<>(words(query));
        List<Match> ranked = entries.stream().map(e -> score(e, query, terms)).filter(Objects::nonNull)
                .sorted(Comparator.comparingDouble(Match::score).reversed()).toList();
        if (ranked.isEmpty()) return List.of();
        Match best = ranked.get(0);
        Set<String> used = new HashSet<>();
        List<Passage> result = new ArrayList<>();
        for (Match hit : ranked) {
            if (hit.score < best.score * 0.30 || (best.exact && !hit.exact)) break;
            if (used.add(hit.passage.document.title)) result.add(hit.passage);
            if (result.size() == topK) break;
        }
        return List.copyOf(result);
    }
}
