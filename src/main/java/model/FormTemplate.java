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

    private String name;
    private List<String> fields;
    // Opciono: za polja ciju vrednost treba SASTAVITI iz vise kolona (npr. "{Ime uplatioca} {Prezime uplatioca}")
    // umesto pronaci jednu kolonu istog naziva - labela polja -> sablon sa {Kolona} oznakama, redovi razdvojeni \n
    private Map<String, String> valueSpecs = Map.of();

    public FormTemplate(String name, List<String> fields) {
        this.name = name;
        this.fields = fields;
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
