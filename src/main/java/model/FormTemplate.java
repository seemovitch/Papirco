package model;

//Sablon formulara - ime formulara i lista polja koja treba popuniti
//made by: @seemovitch

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class FormTemplate {

    // Prazno polje u dokumentu je niz od 3+ donje crte (npr. "ради у фирми______________")
    public static final Pattern BLANK = Pattern.compile("_{3,}");
    // Imenovano polje u sablonu, nazvano po koloni baze: [/*IME*/], {{IME}}, «IME», <<IME>> (Word "mail merge" sabloni)
    public static final Pattern PLACEHOLDER = Pattern.compile(
            "\\[/\\*\\s*([^*\\]]{1,60}?)\\s*\\*/]|\\{\\{\\s*([^{}]{1,60}?)\\s*}}|«\\s*([^«»]{1,60}?)\\s*»|<<\\s*([^<>]{1,60}?)\\s*>>");

    // Naziv polja iz imenovanog polja: "DATUM_ZAPOSLENJA" -> "datum zaposlenja" (poredi se sa kolonom "Datum zaposlenja")
    public static String placeholderLabel(Matcher m) {
        for (int g = 1; g <= m.groupCount(); g++) {
            if (m.group(g) != null) {
                return m.group(g).replace('_', ' ').replaceAll("\\s+", " ").trim().toLowerCase(java.util.Locale.ROOT);
            }
        }
        return "";
    }

    private String name;
    private List<String> fields;
    // Opciono: za polja ciju vrednost treba SASTAVITI iz vise kolona (npr. "{Ime uplatioca} {Prezime uplatioca}")
    // umesto pronaci jednu kolonu istog naziva - labela polja -> sablon sa {Kolona} oznakama, redovi razdvojeni \n
    private Map<String, String> valueSpecs = Map.of();

    // Opciono: drugi nazivi kojima korisnik zove POLJE u recenici ("racun" za "racun primaoca", "suma" za "iznos") -
    // ako su navedeni, vrednosti polja se mogu ukucati direktno u prompt ("iznos 5000, svrha clanarina"), vidi
    // agent.FieldOverrides. Labela polja -> lista naziva (mala slova, bez dijakritika).
    private Map<String, List<String>> fieldAliases = Map.of();
    // Polja cija vrednost iz recenice moze biti i KLJUC za pretragu baze ("za uplatioca Luku Jovanovica"), a ne
    // samo ukucana vrednost
    private java.util.Set<String> lookupLabels = java.util.Set.of();

    // Drugi nazivi kojima korisnik zove ceo obrazac ("prijava", "uplatnica") - da se ne tumace kao uslov pretrage
    private List<String> nicknames = List.of();

    public List<String> getNicknames() {
        return nicknames;
    }

    public void setNicknames(List<String> nicknames) {
        this.nicknames = nicknames == null ? List.of() : nicknames;
    }

    public FormTemplate(String name, List<String> fields) {
        this.name = name;
        this.fields = fields;
    }

    public Map<String, List<String>> getFieldAliases() {
        return fieldAliases;
    }

    public void setFieldAliases(Map<String, List<String>> fieldAliases) {
        this.fieldAliases = fieldAliases == null ? Map.of() : fieldAliases;
    }

    public java.util.Set<String> getLookupLabels() {
        return lookupLabels;
    }

    public void setLookupLabels(java.util.Set<String> lookupLabels) {
        this.lookupLabels = lookupLabels == null ? java.util.Set.of() : lookupLabels;
    }

    public Map<String, String> getValueSpecs() {
        return valueSpecs;
    }

    public void setValueSpecs(Map<String, String> valueSpecs) {
        this.valueSpecs = valueSpecs == null ? Map.of() : valueSpecs;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public List<String> getFields() {
        return fields;
    }

    public void setFields(List<String> fields) {
        this.fields = fields;
    }

    // Pravi sablon direktno iz headera jedne tabele (npr. iz parsiranog dokumenta)
    public static FormTemplate fromTable(String name, TableData table) {
        return new FormTemplate(name, table.getHeaders());
    }

    // Prepoznaje prazna polja u tekstu dokumenta - kao naziv polja uzima tekst koji neposredno
    // prethodi crtama na toj liniji (npr. "ради у фирми______" -> polje "ради у фирми")
    public static FormTemplate detectBlanks(String name, String text) {
        List<String> fields = new ArrayList<>();
        if (text != null) {
            // imenovana polja ([/*IME*/]...) prvo - njihov naziv je naziv kolone
            Matcher named = PLACEHOLDER.matcher(text);
            while (named.find()) {
                String label = placeholderLabel(named);
                if (!label.isEmpty() && !fields.contains(label)) {
                    fields.add(label);
                }
            }
            for (String line : text.split("\\r?\\n")) {
                Matcher matcher = BLANK.matcher(line);
                int labelStart = 0;
                while (matcher.find()) {
                    String label = cleanLabel(line.substring(labelStart, matcher.start()));
                    if (!label.isEmpty()) {
                        fields.add(label);
                    }
                    labelStart = matcher.end();
                }
            }
        }
        return new FormTemplate(name, fields);
    }

    public static String cleanLabel(String rawLabel) {
        return rawLabel.trim().replaceAll("[\\s,:;]+$", "");
    }

    @Override
    public String toString() {
        return "FormTemplate{" +
                "name='" + name + '\'' +
                ", fields=" + fields +
                '}';
    }
}
