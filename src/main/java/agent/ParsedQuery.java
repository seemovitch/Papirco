package agent;

import agent.IntentClassifier.Intent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

// Strukturirano tumacenje prompta - STA je asistent razumeo, odvojeno od toga KAKO se to izvrsava nad tabelom.
// "Prosek plata iz Beograda u excel" -> {namera: AGGREGATE_QUERY, agregat: prosek(Plata), uslovi: [Grad = Beograd],
// odrediste: EXCEL}. Prikazuje se korisniku ("Shvatio sam: ...") i upisuje u dnevnik ucenja (vidi LearningLog), pa se
// i iz dnevnika vidi ne samo sta je korisnik ukucao, nego i kako je to protumaceno.
public record ParsedQuery(Intent intent, Aggregate aggregate, String aggregateColumn, List<Condition> conditions,
                          Range range, List<String> columns, String destination, String analysis) {

    public enum Aggregate { MAX, MIN, AVERAGE, SUM }

    // Uslov "kolona = vrednost" (negated: "kolona nije vrednost")
    public record Condition(String column, String value, boolean negated) {
    }

    // Brojni opseg nad kolonom; min/max su strogi ("vise od"), osim kod "izmedju X i Y" (inclusive)
    public record Range(String column, Double min, Double max, boolean inclusive) {
    }

    public static final ParsedQuery EMPTY = new ParsedQuery(null, null, null, List.of(), null, List.of(), null, null);

    // Analiticko pitanje (Zorka 1.9, vidi Analytics): tumacenje je jedan opis - "brojanje: biracka mesta · uslov: ..."
    public static ParsedQuery analysis(String description) {
        return new ParsedQuery(null, null, null, List.of(), null, List.of(), null, description);
    }

    public ParsedQuery {
        conditions = conditions == null ? List.of() : List.copyOf(conditions);
        columns = columns == null ? List.of() : List.copyOf(columns);
    }

    public boolean isEmpty() {
        return aggregate == null && conditions.isEmpty() && range == null && columns.isEmpty() && (analysis == null || analysis.isBlank());
    }

    // Namera i odrediste se znaju tek na nivou prozora (klasifikator + PromptRouter), model zna samo uslove nad tabelom
    public ParsedQuery withAction(Intent intent, String destination) {
        return new ParsedQuery(intent, aggregate, aggregateColumn, conditions, range, columns, destination, analysis);
    }

    // Za korisnika: "prosek kolone „Plata“ · uslovi: Grad = Beograd · rezultat: u Excel"
    public String describe() {
        List<String> parts = new ArrayList<>();
        if (analysis != null) {
            parts.add(analysis);
        }
        if (aggregate != null) {
            parts.add(aggregateLabel(aggregate) + " kolone „" + aggregateColumn + "“");
        }
        List<String> conds = new ArrayList<>();
        for (Condition c : conditions) {
            conds.add(c.column() + (c.negated() ? " nije " : " = ") + c.value());
        }
        if (range != null) {
            conds.add(describeRange(range));
        }
        if (!conds.isEmpty()) {
            parts.add("uslovi: " + String.join(" i ", conds));
        }
        if (aggregate == null && !columns.isEmpty()) {
            parts.add("prikaz: " + String.join(", ", columns));
        }
        if (destination != null) {
            parts.add("rezultat: " + switch (destination) {
                case "EXCEL" -> "u Excel";
                case "WORD" -> "u Word";
                default -> "u čet";
            });
        }
        return String.join(" · ", parts);
    }

    // Za dnevnik: jedan red bez tabova, citljiv i u Excelu - "AGGREGATE_QUERY | AVERAGE(Plata) | Grad=Beograd | -> EXCEL"
    public String toLogString() {
        List<String> parts = new ArrayList<>();
        parts.add(intent == null ? "?" : intent.name());
        if (analysis != null) {
            parts.add(analysis);
        }
        if (aggregate != null) {
            parts.add(aggregate.name() + "(" + aggregateColumn + ")");
        }
        if (!conditions.isEmpty()) {
            parts.add(conditions.stream().map(c -> c.column() + (c.negated() ? "!=" : "=") + c.value())
                    .collect(Collectors.joining(", ")));
        }
        if (range != null) {
            parts.add(range.column() + " " + (range.min() == null ? "" : (range.inclusive() ? ">=" : ">") + number(range.min()))
                    + (range.min() != null && range.max() != null ? " " : "")
                    + (range.max() == null ? "" : (range.inclusive() ? "<=" : "<") + number(range.max())));
        }
        if (aggregate == null && !columns.isEmpty()) {
            parts.add("kolone: " + String.join(", ", columns));
        }
        if (destination != null) {
            parts.add("-> " + destination);
        }
        return String.join(" | ", parts).replaceAll("[\\t\\r\\n]+", " ");
    }

    private static String aggregateLabel(Aggregate a) {
        return switch (a) {
            case MAX -> "najveća vrednost";
            case MIN -> "najmanja vrednost";
            case AVERAGE -> "prosek";
            case SUM -> "zbir";
        };
    }

    private static String describeRange(Range r) {
        if (r.min() != null && r.max() != null) {
            return r.column() + (r.inclusive() ? " između " + number(r.min()) + " i " + number(r.max())
                    : " veće od " + number(r.min()) + " i manje od " + number(r.max()));
        }
        return r.min() != null ? r.column() + " veće od " + number(r.min()) : r.column() + " manje od " + number(r.max());
    }

    private static String number(double v) {
        return v == Math.floor(v) && !Double.isInfinite(v) ? String.valueOf((long) v) : String.format(Locale.ROOT, "%.2f", v);
    }
}
