package form;

//Pretvara jedan korisnicki napravljen sablon (DOCX pozicioni, isti Definition/Field zapis koji DocxFormTemplates
//danas pravi RUCNO u Java kodu - ili PDF, lista stvarnih AcroForm polja sa prijateljskim nazivima) u obican
//tekst (java.util.Properties) i obrnuto, da bi mogao da se sacuva kao fajl na disku umesto kao Java kod koji
//neko mora da kompajlira. Format je namerno prost kljuc=vrednost tekst (NE Java serijalizacija) da bi ostao
//citljiv i prenosiv izmedju verzija aplikacije - sablon napravljen danas treba da se moze otvoriti i na buducoj
//(ili tudjoj) instalaciji aplikacije.
//made by: @seemovitch

import form.DocxFormTemplates.Definition;
import form.DocxFormTemplates.Field;
import form.DocxFormTemplates.Kind;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

public final class CustomTemplateCodec {

    // Verzija formata ovog fajla (NE verzija sablona samog) - poveca se samo ako se promeni SAM OBLIK
    // template.properties fajla (npr. novo polje koje stariji kod ne bi razumeo), ne pri svakoj izmeni sablona
    public static final int FORMAT_VERSION = 1;

    private CustomTemplateCodec() {
    }

    public enum SourceKind { DOCX, PDF }

    // Jedno PDF polje: prijateljski naziv (sta korisnik kuca/vidi) -> stvarno ime AcroForm polja u PDF-u
    // (vidi Filler.readPdfFormFields) + opcioni {KOLONA} spec za popunjavanje iz baze
    public record PdfField(String label, String acroFieldName, String spec) {
    }

    // sourceFileName = naziv izvornog (praznog) dokumenta UNUTAR .papirco-template zip-a (npr. "source.docx")
    // Tacno jedno od docxDefinition/pdfFields je popunjeno, zavisno od sourceKind
    public record CustomTemplate(String displayName, List<String> nicknames, String sourceFileName,
                                  SourceKind sourceKind, String identityField,
                                  Definition docxDefinition, List<PdfField> pdfFields) {

        public static CustomTemplate docx(String displayName, List<String> nicknames, String sourceFileName, Definition definition) {
            return new CustomTemplate(displayName, nicknames, sourceFileName, SourceKind.DOCX, definition.nameLabel(), definition, null);
        }

        public static CustomTemplate pdf(String displayName, List<String> nicknames, String sourceFileName, String identityField, List<PdfField> fields) {
            return new CustomTemplate(displayName, nicknames, sourceFileName, SourceKind.PDF, identityField, null, fields);
        }
    }

    public static Properties encode(CustomTemplate template) {
        Properties p = new Properties();
        p.setProperty("papircoTemplateFormatVersion", String.valueOf(FORMAT_VERSION));
        p.setProperty("displayName", template.displayName());
        p.setProperty("nicknames", String.join(", ", template.nicknames()));
        p.setProperty("sourceFileName", template.sourceFileName());
        p.setProperty("sourceKind", template.sourceKind().name());
        if (template.identityField() != null) {
            p.setProperty("identityField", template.identityField());
        }

        if (template.sourceKind() == SourceKind.DOCX) {
            List<Field> fields = template.docxDefinition().fields();
            p.setProperty("fields.count", String.valueOf(fields.size()));
            for (int i = 0; i < fields.size(); i++) {
                Field f = fields.get(i);
                String prefix = "field." + i + ".";
                p.setProperty(prefix + "label", f.label());
                p.setProperty(prefix + "kind", f.kind().name());
                if (f.text() != null) {
                    p.setProperty(prefix + "text", f.text());
                }
                if (f.pattern() != null) {
                    p.setProperty(prefix + "pattern", f.pattern());
                }
                p.setProperty(prefix + "table", String.valueOf(f.table()));
                p.setProperty(prefix + "row", String.valueOf(f.row()));
                p.setProperty(prefix + "col", String.valueOf(f.col()));
                p.setProperty(prefix + "count", String.valueOf(f.count()));
                if (f.spec() != null) {
                    p.setProperty(prefix + "spec", f.spec());
                }
            }
        } else {
            List<PdfField> fields = template.pdfFields();
            p.setProperty("pdfFields.count", String.valueOf(fields.size()));
            for (int i = 0; i < fields.size(); i++) {
                PdfField f = fields.get(i);
                String prefix = "pdfField." + i + ".";
                p.setProperty(prefix + "label", f.label());
                p.setProperty(prefix + "acroFieldName", f.acroFieldName());
                if (f.spec() != null) {
                    p.setProperty(prefix + "spec", f.spec());
                }
            }
        }
        return p;
    }

    public static CustomTemplate decode(Properties p) {
        int version = parseIntOr(p.getProperty("papircoTemplateFormatVersion"), 0);
        if (version > FORMAT_VERSION) {
            throw new IllegalArgumentException("Ovaj šablon je napravljen novijom verzijom Papirco-a (format "
                    + version + ", ova verzija razume do " + FORMAT_VERSION + ") - ažuriraj aplikaciju.");
        }

        String displayName = p.getProperty("displayName", "Šablon");
        String nicknamesRaw = p.getProperty("nicknames", "");
        List<String> nicknames = nicknamesRaw.isBlank() ? List.of()
                : Arrays.stream(nicknamesRaw.split(","))
                        .map(String::trim)
                        .filter(s -> !s.isEmpty())
                        .collect(Collectors.toList());
        String sourceFileName = p.getProperty("sourceFileName", "source.docx");
        SourceKind sourceKind = SourceKind.valueOf(p.getProperty("sourceKind", "DOCX"));
        String identityField = p.getProperty("identityField");

        if (sourceKind == SourceKind.DOCX) {
            int count = parseIntOr(p.getProperty("fields.count"), 0);
            List<Field> fields = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                String prefix = "field." + i + ".";
                String label = p.getProperty(prefix + "label");
                Kind kind = Kind.valueOf(p.getProperty(prefix + "kind"));
                String text = p.getProperty(prefix + "text");
                String pattern = p.getProperty(prefix + "pattern");
                int table = parseIntOr(p.getProperty(prefix + "table"), 0);
                int row = parseIntOr(p.getProperty(prefix + "row"), 0);
                int col = parseIntOr(p.getProperty(prefix + "col"), 0);
                int cnt = parseIntOr(p.getProperty(prefix + "count"), 0);
                String spec = p.getProperty(prefix + "spec");
                fields.add(new Field(label, kind, text, pattern, table, row, col, cnt, spec));
            }
            return new CustomTemplate(displayName, nicknames, sourceFileName, sourceKind, identityField,
                    new Definition(fields, identityField), null);
        } else {
            int count = parseIntOr(p.getProperty("pdfFields.count"), 0);
            List<PdfField> fields = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                String prefix = "pdfField." + i + ".";
                fields.add(new PdfField(p.getProperty(prefix + "label"), p.getProperty(prefix + "acroFieldName"),
                        p.getProperty(prefix + "spec")));
            }
            return new CustomTemplate(displayName, nicknames, sourceFileName, sourceKind, identityField, null, fields);
        }
    }

    private static int parseIntOr(String text, int fallback) {
        if (text == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException e) {
            return fallback;
        }
    }
}
