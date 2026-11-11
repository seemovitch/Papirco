package form;

//Popunjava "formular" tako sto pravi folder na Desktopu i upisuje rezultate ekstrakcije u fajlove,
//ili direktno popunjava prazna polja (____) u .docx sablonu - za jednu osobu ili za vise njih odjednom
//made by: @seemovitch

import model.FormTemplate;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDResources;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.interactive.form.PDAcroForm;
import org.apache.pdfbox.pdmodel.interactive.form.PDField;
import org.apache.pdfbox.pdmodel.interactive.form.PDTerminalField;
import org.apache.pdfbox.pdmodel.interactive.form.PDVariableText;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import utils.grammarUtils;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Filler {

    private static final int MAX_FILE_NAME_LENGTH = 80;

    // napredak popunjavanja vise obrazaca (gotovo, ukupno) - za liniju napretka u prozoru; null = bez javljanja
    private java.util.function.BiConsumer<Integer, Integer> progress;

    public Filler withProgress(java.util.function.BiConsumer<Integer, Integer> listener) {
        this.progress = listener;
        return this;
    }

    private void reportProgress(int done, int total) {
        if (progress != null) {
            progress.accept(done, total);
        }
    }

    // Predlozi koji u srpskom OBAVEZNO traze genitiv (npr. "iz Beograda", ne "iz Beograd") - ako labela
    // neposredno pre praznog polja zavrsava jednim od njih, upisana vrednost se prvo deklinira u genitiv
    private static final Pattern GENITIVE_PREPOSITION_BEFORE_BLANK = Pattern.compile("\\b(iz|od|do|kod|bez|posle)\\s*$", Pattern.CASE_INSENSITIVE);

    // Vraca putanju do foldera, ili null ako nijedan rezultat nije imao sadrzaj (nista se ne upisuje na Desktop)
    public Path fill(Map<String, String> results) throws IOException {
        return fill(results, "Rezultati");
    }

    // Imenovanje generisanih fajlova (svuda isto): "<sta je (osoba, grad, naziv dokumenta...)> - <sta je uradjeno>", bez
    // vremenske oznake i bez "_" ("Luka Jovanović - popunjeno", "Beograd - izvod", "Podaci - dopuna", "... - spojeno").
    // Isto ime se nikad ne pregazi - dobija " (2)", " (3)"...
    public Path fill(Map<String, String> results, String subject) throws IOException {
        Path folder = uniquePath(resolveDesktop(), name(subject, "izvod"), "");
        boolean wroteSomething = false;

        for (Map.Entry<String, String> entry : results.entrySet()) {
            if (entry.getValue() == null || entry.getValue().isBlank()) {
                continue;
            }
            if (!wroteSomething) {
                Files.createDirectories(folder);
                wroteSomething = true;
            }
            Files.writeString(uniquePath(folder, sanitizeFileName(entry.getKey()), ".txt"), entry.getValue());
        }

        return wroteSomething ? folder : null;
    }

    // Cuva ceo transkript cet-a kao .txt fajl na Desktop (dugme "Izvezi razgovor" u gornjoj traci)
    public Path exportChatLog(String content) throws IOException {
        return exportChatLog(content, "Papirco");
    }

    public Path exportChatLog(String content, String subject) throws IOException {
        Path folder = resolveDesktop();
        Files.createDirectories(folder);
        Path outputFile = uniquePath(folder, name(subject, "razgovor"), ".txt");
        Files.writeString(outputFile, content);
        return outputFile;
    }

    // Pravi novi .xlsx fajl na Desktop sa datim zaglavljima i redovima (npr. rezultat EXTRACT_INFORMATION
    // upita kad korisnik izabere "Excel" umesto "u cetu") - samo kolone koje su stvarno prosledjene se pisu,
    // bez ostatka originalne tabele. Vraca null ako nema nijednog reda (nista se ne upisuje na Desktop).
    public Path exportExcel(List<String> headers, List<List<String>> rows) throws IOException {
        return exportExcel(headers, rows, "Podaci", "izvod");
    }

    // subject = osoba/grad/naziv na koji se fajl odnosi, action = sta je uradjeno ("izvod", "spojeno"...)
    public Path exportExcel(List<String> headers, List<List<String>> rows, String subject, String action) throws IOException {
        if (headers.isEmpty() || rows.isEmpty()) {
            return null;
        }
        Path folder = resolveDesktop();
        Files.createDirectories(folder);
        Path outputFile = uniquePath(folder, name(subject, action), ".xlsx");
        writeExcelToPath(outputFile, headers, rows);
        return outputFile;
    }

    // Pravi nov .docx na Desktopu sa naslovom i tabelom (zaglavlja + redovi) - Word varijanta exportExcel
    public Path exportWord(List<String> headers, List<List<String>> rows) throws IOException {
        return exportWord(headers, rows, "Podaci", "izvod");
    }

    // Tekst koji je napisala Zorka MEGA (izvestaj, dopis...) kao Word: naslov pa pasusi; fajl na Desktopu
    public Path exportText(String title, String text) throws IOException {
        if (text == null || text.isBlank()) {
            return null;
        }
        Path folder = resolveDesktop();
        Files.createDirectories(folder);
        String t = title == null || title.isBlank() ? "Dokument" : title;
        Path outputFile = uniquePath(folder, clean(t).length() > 60 ? clean(t).substring(0, 60).trim() : clean(t), ".docx");
        try (XWPFDocument doc = new XWPFDocument(); OutputStream out = Files.newOutputStream(outputFile)) {
            XWPFRun head = doc.createParagraph().createRun();
            head.setBold(true);
            head.setFontSize(14);
            head.setText(t);
            for (String paragraph : text.split("\\n")) {
                doc.createParagraph().createRun().setText(paragraph.trim());
            }
            doc.write(out);
        }
        return outputFile;
    }

    public Path exportWord(List<String> headers, List<List<String>> rows, String subject, String action) throws IOException {
        if (headers.isEmpty() || rows.isEmpty()) {
            return null;
        }
        Path folder = resolveDesktop();
        Files.createDirectories(folder);
        Path outputFile = uniquePath(folder, name(subject, action), ".docx");
        try (XWPFDocument doc = new XWPFDocument(); OutputStream out = Files.newOutputStream(outputFile)) {
            XWPFRun title = doc.createParagraph().createRun();
            title.setBold(true);
            title.setFontSize(14);
            title.setText(clean(subject) + " - " + action);
            org.apache.poi.xwpf.usermodel.XWPFTable table = doc.createTable(rows.size() + 1, headers.size());
            for (int c = 0; c < headers.size(); c++) {
                XWPFRun r = table.getRow(0).getCell(c).getParagraphs().get(0).createRun();
                r.setBold(true);
                r.setText(headers.get(c));
            }
            for (int r = 0; r < rows.size(); r++) {
                List<String> row = rows.get(r);
                for (int c = 0; c < headers.size(); c++) {
                    table.getRow(r + 1).getCell(c).getParagraphs().get(0).createRun().setText(c < row.size() && row.get(c) != null ? row.get(c) : "");
                }
            }
            doc.write(out);
        }
        return outputFile;
    }
    // Cuva AZURIRANU verziju ucitane Excel tabele (posle popunjavanja praznog polja i/ili dodavanja novog
    // reda/kolone preko cet-a) kao nov fajl na Desktop - original se ne dira. Ime prati original:
    // "<naziv originalnog fajla> - dopuna - <timestamp>.xlsx". Koristi se SAMO za PRVU izmenu u sesiji -
    // svaka sledeca izmena nad istim ucitanim dokumentom nastavlja da azurira TAJ isti "dopuna" fajl
    // (vidi overwriteExcel), umesto da svaki put pravi nov fajl sa novim timestampom.
    public Path exportUpdatedExcel(List<String> headers, List<List<String>> rows, String originalFileName) throws IOException {
        if (headers.isEmpty() || rows.isEmpty()) {
            return null;
        }
        String baseName = Path.of(originalFileName).getFileName().toString().replaceFirst("(?i)\\.xlsx?$", "");
        Path folder = resolveDesktop();
        Files.createDirectories(folder);
        Path outputFile = uniquePath(folder, name(baseName, "dopuna"), ".xlsx");
        writeExcelToPath(outputFile, headers, rows);
        return outputFile;
    }

    // Upisuje na TACNO datu putanju - koristi se da se nastavi rad na VEC napravljenom "dopuna" fajlu
    // (isti fajl se azurira umesto da se pravi nov pri svakoj sledecoj izmeni)
    public void overwriteExcel(Path outputFile, List<String> headers, List<List<String>> rows) throws IOException {
        writeExcelToPath(outputFile, headers, rows);
    }

    private void writeExcelToPath(Path outputFile, List<String> headers, List<List<String>> rows) throws IOException {
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Rezultati");

            Row headerRow = sheet.createRow(0);
            for (int c = 0; c < headers.size(); c++) {
                headerRow.createCell(c).setCellValue(headers.get(c));
            }

            for (int r = 0; r < rows.size(); r++) {
                Row row = sheet.createRow(r + 1);
                List<String> values = rows.get(r);
                for (int c = 0; c < values.size(); c++) {
                    row.createCell(c).setCellValue(values.get(c));
                }
            }

            for (int c = 0; c < headers.size(); c++) {
                sheet.autoSizeColumn(c);
            }

            try (OutputStream out = Files.newOutputStream(outputFile)) {
                workbook.write(out);
            }
        }
    }

    // Popunjava .docx sablon za JEDNU osobu i cuva ga u novi timestampovani folder na Desktop.
    // Vraca null ako nijedno polje nije moglo da se popuni (originalni sablon nije ni dirnut).
    public Path fillDocxTemplate(String templatePath, Map<String, String> fieldValues) throws IOException {
        byte[] filled = fillDocxBytes(templatePath, fieldValues);
        if (filled == null) {
            return null;
        }

        Path folder = pdfOutputFolder(templatePath);
        Files.createDirectories(folder);
        Path outputFile = uniquePath(folder, outputStem(templatePath, fieldValues, null), ".docx");
        Files.write(outputFile, filled);
        return outputFile;
    }

    // Popunjava ISTI .docx sablon za SVAKU osobu u listi (npr. "za sve iz Beograda") - jedan primerak po
    // osobi, svi u jednom zajednickom folderu na Desktop. Vraca putanju do foldera, ili null ako nijedna
    // osoba nije rezultovala bar jednim popunjenim poljem.
    public Path fillDocxTemplateForAll(String templatePath, List<Map<String, String>> allFieldValues) throws IOException {
        return fillDocxTemplateForAllTo(templatePath, allFieldValues,
                pdfOutputFolder(templatePath));
    }

    // Isto, ali u zadati folder (koristi se za proveru bez zatrpavanja Desktopa).
    public Path fillDocxTemplateForAllTo(String templatePath, List<Map<String, String>> allFieldValues, Path folder) throws IOException {
        boolean wroteAny = false;
        int count = 0;
        int index = 0;
        for (Map<String, String> fieldValues : allFieldValues) {
            reportProgress(index++, allFieldValues.size());
            byte[] filled = fillDocxBytes(templatePath, fieldValues);
            if (filled == null) {
                continue;
            }
            if (!wroteAny) {
                Files.createDirectories(folder);
            }
            count++;
            String ext = templatePath.toLowerCase(java.util.Locale.ROOT).endsWith(".xlsx") ? ".xlsx" : ".docx";
            // isto ime (npr. ista ustanova u vise redova) - " (2)", " (3)"... umesto pregazivanja
            Files.write(uniquePath(folder, outputStem(templatePath, fieldValues, count), ext), filled);
            wroteAny = true;
        }

        return wroteAny ? folder : null;
    }

    // Cita imena polja iz PDF AcroForm-a (interaktivnog/popunjivog formulara) - prazna lista ako PDF nema
    // takva polja (npr. skeniran ili "ravan" PDF bez formularskih polja - taj slucaj se ne moze popuniti).
    public List<String> readPdfFormFields(String pdfPath) throws IOException {
        try (PDDocument document = PDDocument.load(new File(pdfPath))) {
            PDAcroForm acroForm = document.getDocumentCatalog().getAcroForm();
            if (acroForm == null) {
                return List.of();
            }
            // getFieldTree obilazi i ugnjezdena polja - neki formulari (npr. XFA/LiveCycle) imaju samo jedan
            // vrhovni kontejner ("topmostSubform[0]"), a prava polja su njegova deca. Uzimaju se samo
            // krajnja (terminalna) polja jer se samo ona stvarno popunjavaju.
            List<String> names = new ArrayList<>();
            for (PDField field : acroForm.getFieldTree()) {
                if (field instanceof PDTerminalField) {
                    names.add(field.getFullyQualifiedName());
                }
            }
            return names;
        }
    }

    // Folder za popunjene PDF-ove: "<naziv sablona> - popunjeno" na Desktopu (bez vremenske oznake - svi popunjeni
    // primerci istog sablona se skupljaju na jednom mestu)
    private Path pdfOutputFolder(String templatePath) {
        return resolveDesktop().resolve(baseName(templatePath) + " - popunjeno");
    }

    // Popunjava PDF AcroForm za JEDNU osobu i cuva ga u folder "<naziv sablona> - popunjeno" na Desktopu.
    // Vraca null ako PDF nema formularska polja ili nijedno polje nije moglo da se popuni.
    public Path fillPdfForm(String templatePath, Map<String, String> fieldValues) throws IOException {
        byte[] filled = fillPdfBytes(templatePath, fieldValues);
        if (filled == null) {
            return null;
        }

        Path folder = pdfOutputFolder(templatePath);
        Files.createDirectories(folder);
        Path outputFile = uniquePath(folder, outputStem(templatePath, fieldValues, null), ".pdf");
        Files.write(outputFile, filled);
        return outputFile;
    }

    // Popunjava ISTI PDF AcroForm sablon za SVAKU osobu u listi - isto kao fillDocxTemplateForAll, samo za
    // PDF formulare sa pravim (interaktivnim) poljima. Rezultat ide u "<naziv sablona> - popunjeno" na Desktopu.
    // Vraca null ako nijedna osoba nije rezultovala bar jednim popunjenim poljem.
    public Path fillPdfFormForAll(String templatePath, List<Map<String, String>> allFieldValues) throws IOException {
        return fillPdfFormForAll(templatePath, allFieldValues, pdfOutputFolder(templatePath));
    }

    // Isto, ali u zadati folder (koristi se i za proveru/trening bez zatrpavanja Desktopa). Ista osoba sa vise
    // uplata daje ista imena fajlova - unutar JEDNOG poziva se zato dodaje " (2)", " (3)"..., da se primerci ne
    // pregaze medjusobno; fajl iz nekog ranijeg poziva sa istim imenom se zamenjuje novim.
    public Path fillPdfFormForAll(String templatePath, List<Map<String, String>> allFieldValues, Path folder) throws IOException {
        boolean wroteAny = false;
        int count = 0;
        int index = 0;
        for (Map<String, String> fieldValues : allFieldValues) {
            reportProgress(index++, allFieldValues.size());
            byte[] filled = fillPdfBytes(templatePath, fieldValues);
            if (filled == null) {
                continue;
            }
            if (!wroteAny) {
                Files.createDirectories(folder);
            }
            count++;
            Files.write(uniquePath(folder, outputStem(templatePath, fieldValues, count), ".pdf"), filled);
            wroteAny = true;
        }

        return wroteAny ? folder : null;
    }

    // Otvara PDF, popunjava svako AcroForm polje cije ime (fully-qualified) odgovara nekom kljucu u
    // fieldValues (kljucevi vec dolaze resolveovani preko model.matchField, isto kao za .docx), i vraca
    // popunjeni PDF kao bajtove. Vraca null ako PDF nema AcroForm ili nijedno polje nije popunjeno.
    private byte[] fillPdfBytes(String templatePath, Map<String, String> fieldValues) throws IOException {
        try (PDDocument document = PDDocument.load(new File(templatePath))) {
            PDAcroForm acroForm = document.getDocumentCatalog().getAcroForm();
            if (acroForm == null) {
                return null;
            }

            // Poznati sabloni imaju citljive labele umesto pravih imena polja (vidi PdfTemplateFields), ili za
            // korisnicki napravljen sablon, u RuntimeTemplateRegistry (ucitano u ovoj sesiji preko Uredjivaca sablona)
            String fileName = Path.of(templatePath).getFileName().toString();
            Map<String, String> labelToField = PdfTemplateFields.forFile(fileName);
            if (labelToField.isEmpty()) {
                labelToField = RuntimeTemplateRegistry.pdfFieldsFor(fileName);
            }

            boolean filledAny = false;
            PDFont[] unicodeFont = {null};
            for (Map.Entry<String, String> entry : fieldValues.entrySet()) {
                String value = entry.getValue();
                if (value == null || value.isBlank()) {
                    continue;
                }
                PDField field = acroForm.getField(labelToField.getOrDefault(entry.getKey(), entry.getKey()));
                if (field == null) {
                    continue;
                }
                setPdfFieldValue(document, acroForm, field, value, unicodeFont);
                filledAny = true;
            }

            if (!filledAny) {
                return null;
            }

            // XFA formulari (Adobe LiveCycle) imaju i "XFA" sloj koji ima prednost nad AcroForm poljima u
            // Adobe Readeru - bez uklanjanja tog sloja bi upisane vrednosti ostale nevidljive
            if (acroForm.hasXFA()) {
                acroForm.setXFA(null);
            }

            // Neki formulari (npr. Nalog za uplatu) su "zakljucani" dozvolama (enkripcija sa praznom lozinkom
            // za otvaranje) - PDFBox ih otvori, ali odbija da snimi izmenjenu kopiju dok se zastita ne skine
            if (document.isEncrypted()) {
                document.setAllSecurityToBeRemoved(true);
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    // Otvara .docx sablon, popunjava svako prazno polje (___) cijim naziv (tekst pre crta na tom redu)
    // odgovara nekom kljucu u fieldValues, i vraca popunjeni dokument kao bajtove. Vraca null ako nijedno
    // polje nije popunjeno.
    // Poznati Excel obrazac (budzet): vrednosti idu u tacno odredjene celije prvog lista; brojevi se upisuju kao brojevi.
    // Vraca null ako nijedna celija nije popunjena.
    private byte[] fillXlsxBytes(String templatePath, Map<String, String> fieldValues) throws IOException {
        DocxFormTemplates.Definition known = DocxFormTemplates.forFile(Path.of(templatePath).getFileName().toString());
        if (known == null) {
            return null;
        }
        try (InputStream in = Files.newInputStream(Path.of(templatePath));
             XSSFWorkbook workbook = new XSSFWorkbook(in)) {
            boolean filledAny = false;
            for (DocxFormTemplates.Field f : known.fields()) {
                String value = fieldValues.get(f.label());
                if (value == null || value.isBlank()) {
                    continue;
                }
                Sheet sheet = workbook.getSheetAt(f.table());
                Row row = sheet.getRow(f.row()) != null ? sheet.getRow(f.row()) : sheet.createRow(f.row());
                org.apache.poi.ss.usermodel.Cell cell = row.getCell(f.col()) != null ? row.getCell(f.col()) : row.createCell(f.col());
                String v = value.strip();
                // "12.500" (srpski) = 12500, "12.500,50" = 12500.5, "12,500.00" (iz baze) = 12500, "1,5" = 1.5
                Double number = utils.NumberParser.parse(v, true);
                if (number != null) {
                    cell.setCellValue(number);
                } else {
                    cell.setCellValue(v);
                }
                filledAny = true;
            }
            if (!filledAny) {
                return null;
            }
            workbook.setForceFormulaRecalculation(true);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private byte[] fillDocxBytes(String templatePath, Map<String, String> fieldValues) throws IOException {
        if (templatePath.toLowerCase(java.util.Locale.ROOT).endsWith(".xlsx")) {
            return fillXlsxBytes(templatePath, fieldValues);
        }
        // Poznati obrasci (prazne celije tabele, redovi ispod naslova, kucice...) - polozaj polja je definisan u DocxFormTemplates
        // (ugradjeno) ili, za korisnicki napravljen sablon iz Uredjivaca sablona, u RuntimeTemplateRegistry (ucitano u ovoj sesiji)
        String fileName = Path.of(templatePath).getFileName().toString();
        DocxFormTemplates.Definition known = DocxFormTemplates.forFile(fileName);
        if (known == null) {
            known = RuntimeTemplateRegistry.docxFor(fileName);
        }
        if (known != null) {
            try (InputStream in = Files.newInputStream(Path.of(templatePath));
                 XWPFDocument document = new XWPFDocument(in)) {
                if (!DocxFormFiller.fill(document, known.fields(), fieldValues)) {
                    return null;
                }
                ByteArrayOutputStream out = new ByteArrayOutputStream();
                document.write(out);
                return out.toByteArray();
            }
        }

        boolean[] filledAny = {false};
        try (InputStream in = Files.newInputStream(Path.of(templatePath));
             XWPFDocument document = new XWPFDocument(in)) {

            // tekst dokumenta i celije tabela (sabloni cesto stoje u tabeli)
            List<XWPFParagraph> paragraphs = new ArrayList<>(document.getParagraphs());
            for (org.apache.poi.xwpf.usermodel.XWPFTable table : document.getTables()) {
                for (org.apache.poi.xwpf.usermodel.XWPFTableRow row : table.getRows()) {
                    for (org.apache.poi.xwpf.usermodel.XWPFTableCell cell : row.getTableCells()) {
                        paragraphs.addAll(cell.getParagraphs());
                    }
                }
            }
            for (XWPFParagraph paragraph : paragraphs) {
                fillPlaceholders(paragraph, fieldValues, filledAny);
                fillParagraph(paragraph, fieldValues, filledAny);
            }

            if (!filledAny[0]) {
                return null;
            }

            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.write(out);
            return out.toByteArray();
        }
    }

    private static final String UNICODE_FONT_RESOURCE = "/fonts/LiberationSans-Regular.ttf";
    private static final String UNICODE_FONT_NAME = "LiberationSans";

    // Font ugradjen u PDF polje cesto nema sva srpska slova (npr. WinAnsi ima š i ž, ali NEMA č, ć, đ) - PDFBox
    // tada baci IllegalArgumentException pri crtanju vrednosti. Tada se u polje ugradi Liberation Sans (isti
    // izgled kao Arial, ima sva latinicna i cirilicna slova) i vrednost se upise sa dijakriticima. Tek ako ni to
    // ne uspe, vrednost se upisuje bez dijakritika (č->c, ć->c, đ->dj...), umesto da cela popuna pukne.
    private void setPdfFieldValue(PDDocument document, PDAcroForm acroForm, PDField field, String value,
                                  PDFont[] unicodeFont) throws IOException {
        try {
            field.setValue(value);
            return;
        } catch (IllegalArgumentException unsupportedGlyph) {
            // nastavlja se ugradjenim fontom
        }

        if (field instanceof PDVariableText variableText) {
            try {
                if (unicodeFont[0] == null) {
                    try (InputStream in = Filler.class.getResourceAsStream(UNICODE_FONT_RESOURCE)) {
                        if (in != null) {
                            // bez podskupa (subset): podskup se upisuje tek pri snimanju dokumenta, a izgled polja
                            // se gradi pre toga iz kopije fonta bez podataka - font bi u fajlu ostao neugradjen
                            unicodeFont[0] = PDType0Font.load(document, in, false);
                        }
                    }
                }
                if (unicodeFont[0] != null) {
                    PDResources resources = acroForm.getDefaultResources();
                    if (resources == null) {
                        resources = new PDResources();
                        acroForm.setDefaultResources(resources);
                    }
                    resources.put(COSName.getPDFName(UNICODE_FONT_NAME), unicodeFont[0]);
                    variableText.setDefaultAppearance(appearanceWithUnicodeFont(
                            variableText.getDefaultAppearance() != null ? variableText.getDefaultAppearance()
                                    : acroForm.getDefaultAppearance()));
                    field.setValue(value);
                    return;
                }
            } catch (IllegalArgumentException | IOException embeddedFontFailed) {
                // pada se na vrednost bez dijakritika
            }
        }
        field.setValue(grammarUtils.foldDiacritics(value));
    }

    // "/Helv 10 Tf 0 g" -> "/LiberationSans 10 Tf 0 g" (velicina i boja ostaju, menja se samo font)
    private static String appearanceWithUnicodeFont(String defaultAppearance) {
        String da = defaultAppearance == null ? "" : defaultAppearance;
        Matcher m = Pattern.compile("/\\S+\\s+(-?[\\d.]+)\\s+Tf").matcher(da);
        if (m.find()) {
            return da.substring(0, m.start()) + "/" + UNICODE_FONT_NAME + " " + m.group(1) + " Tf" + da.substring(m.end());
        }
        return "/" + UNICODE_FONT_NAME + " 0 Tf 0 g";
    }

    // Imenovana polja ([/*IME*/], {{IME}}, «IME», <<IME>>) -> vrednost; polje moze biti razbijeno na vise delova
    // teksta (Word ga cesto podeli), pa se trazi u celom pasusu i menja deo po deo, uz zadrzan izgled prvog dela
    private void fillPlaceholders(XWPFParagraph paragraph, Map<String, String> fieldValues, boolean[] filledAny) {
        List<XWPFRun> runs = paragraph.getRuns();
        if (runs.isEmpty()) {
            return;
        }
        StringBuilder full = new StringBuilder();
        int[] starts = new int[runs.size()];
        for (int i = 0; i < runs.size(); i++) {
            starts[i] = full.length();
            String t = runs.get(i).getText(0);
            full.append(t == null ? "" : t);
        }
        Matcher m = FormTemplate.PLACEHOLDER.matcher(full);
        List<int[]> hits = new ArrayList<>();
        List<String> values = new ArrayList<>();
        while (m.find()) {
            String value = fieldValues.get(FormTemplate.placeholderLabel(m));
            if (value != null && !value.isBlank()) {
                hits.add(new int[]{m.start(), m.end()});
                String v = value.strip();
                values.add(grammarUtils.isCyrillic(full.toString()) ? grammarUtils.latToCyr(v) : v);
            }
        }
        // od kraja ka pocetku - raniji polozaji ostaju tacni
        for (int h = hits.size() - 1; h >= 0; h--) {
            int start = hits.get(h)[0];
            int end = hits.get(h)[1];
            int first = runAt(starts, start);
            int last = runAt(starts, end - 1);
            String firstText = text(runs.get(first));
            if (first == last) {
                runs.get(first).setText(firstText.substring(0, start - starts[first]) + values.get(h)
                        + firstText.substring(end - starts[first]), 0);
            } else {
                runs.get(first).setText(firstText.substring(0, start - starts[first]) + values.get(h), 0);
                for (int r = first + 1; r < last; r++) {
                    runs.get(r).setText("", 0);
                }
                String lastText = text(runs.get(last));
                runs.get(last).setText(lastText.substring(Math.min(lastText.length(), end - starts[last])), 0);
            }
            filledAny[0] = true;
        }
    }

    private static int runAt(int[] starts, int offset) {
        int r = 0;
        for (int i = 0; i < starts.length; i++) {
            if (starts[i] <= offset) {
                r = i;
            }
        }
        return r;
    }

    private static String text(XWPFRun run) {
        String t = run.getText(0);
        return t == null ? "" : t;
    }

    // Prazno polje za datum izdavanja ("U Novom Sadu, dana ____", "Datum: ____", "Datum izdavanja ____") bez vrednosti iz
    // baze dobija danasnji datum; "datum rodjenja", "datum zaposlenja" i sl. NE (to su podaci osobe)
    public static boolean isIssueDateLabel(String label) {
        String l = grammarUtils.normalizeForMatch(label == null ? "" : label).toLowerCase(java.util.Locale.ROOT).trim();
        return l.matches("(.*[\\s,])?dana") || l.matches("(.*[\\s,])?(datum|datum izdavanja|datum izdavanja potvrde)")
                || l.matches("(.*[\\s,])?(date|date of issue)");
    }

    private void fillParagraph(XWPFParagraph paragraph, Map<String, String> fieldValues, boolean[] filledAny) {
        for (XWPFRun run : paragraph.getRuns()) {
            String text = run.getText(0);
            if (text == null) {
                continue;
            }

            Matcher matcher = FormTemplate.BLANK.matcher(text);
            if (!matcher.find()) {
                continue;
            }

            String label = FormTemplate.cleanLabel(text.substring(0, matcher.start()));
            String value = fieldValues.get(label);
            if ((value == null || value.isBlank()) && isIssueDateLabel(label)) {
                value = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("dd.MM.yyyy."));
            }
            if (value == null || value.isBlank()) {
                continue;
            }

            // Ako labela zavrsava predlogom koji trazi genitiv (npr. "koji je iz"), vrednost se prvo
            // deklinira ("Beograd" -> "Beograda") - gramaticki je obavezno u srpskom, ne stilska varijacija.
            // Brojevi (npr. iznos posle "od") se NE deklinuju - "od" trazi genitiv samo za imenice.
            boolean isNumeric = value.matches("[\\d.,\\s]+");
            boolean needsGenitive = !isNumeric && GENITIVE_PREPOSITION_BEFORE_BLANK.matcher(grammarUtils.normalizeToLatin(label)).find();
            String declinedValue = needsGenitive ? grammarUtils.toGenitiveCase(value) : value;

            // Upisana vrednost prati pismo sablona - ako je red na cirilici, vrednost (npr. "Beograd" iz
            // latinicnog izvora) se transliteruje na cirilicu pre upisa, i obrnuto ako je red na latinici
            String scriptMatchedValue = grammarUtils.isCyrillic(text) ? grammarUtils.latToCyr(declinedValue) : grammarUtils.cyrToLat(declinedValue);

            run.setText(text.substring(0, matcher.start()) + " " + scriptMatchedValue, 0);
            filledAny[0] = true;
        }
    }

    private String baseName(String templatePath) {
        // nazivi sablona su "Zahtev-Informacije-Od-Javnog-znacaja" / "Nalog_Za_Uplatu" - crtice i podvlake postaju razmaci
        return sanitizeFileName(Path.of(templatePath).getFileName().toString().replaceFirst("(?i)\\.\\w+$", "").replaceAll("[\\-]+", " ")); 
    }

    // Ime izlaznog fajla (bez ekstenzije): "<osoba> - <naziv sablona> - popunjeno". Prvo popunjeno polje je po konvenciji
    // ime osobe (vidi AIInfoExtractor.resolveFormFields); kad ime nije poznato, "<naziv sablona> - popunjeno" (uz redni
    // broj kad se popunjava za vise osoba odjednom, da se fajlovi ne preklapaju).
    private String outputStem(String templatePath, Map<String, String> fieldValues, Integer index) {
        String templateFile = Path.of(templatePath).getFileName().toString();
        String baseName = baseName(templatePath);
        String extension = templateFile.contains(".") ? templateFile.substring(templateFile.lastIndexOf('.') + 1) : "";
        // Ime fajla po osobi: polje sa imenom ako ga sablon ima ("ime i prezime", "uplatilac"), inace prva vrednost
        String personName = null;
        // polje po kojem se fajl zove za poznate obrasce (npr. "naziv ustanove"), pa opsta polja sa imenom osobe
        List<String> nameFields = new ArrayList<>();
        DocxFormTemplates.Definition known = DocxFormTemplates.forFile(templateFile);
        if (known != null && known.nameLabel() != null) {
            nameFields.add(known.nameLabel());
        }
        nameFields.addAll(List.of("ime i prezime", "uplatilac", "ime", "prezime"));
        for (String nameField : nameFields) {
            String v = fieldValues.get(nameField);
            if (v != null && !v.isBlank()) {
                personName = v;
                break;
            }
        }
        // odvojena polja "ime" i "prezime" ([/*IME*/] [/*PREZIME*/]) - fajl nosi oba ("Milica Marić - ..."), ne samo ime
        String first = fieldValues.get("ime");
        String last = fieldValues.get("prezime");
        if (first != null && !first.isBlank() && last != null && !last.isBlank() && personName != null && personName.equals(first)) {
            personName = first.strip() + " " + last.strip();
        }
        if (personName == null) {
            personName = fieldValues.values().stream().findFirst().orElse(null);
        }
        // Vrednost moze imati vise redova (npr. ime + adresa) - za ime fajla se koristi samo prvi red
        if (personName != null) {
            personName = personName.strip().split("\\R", 2)[0];
        }
        if (personName != null && !personName.isBlank()) {
            return sanitizeFileName(personName) + " - " + baseName + " - popunjeno";
        }
        return baseName + " - popunjeno" + (index != null ? " " + index : "");
    }

    // "<subject> - <action>" - deo imena bez ekstenzije
    private String name(String subject, String action) {
        return sanitizeFileName(subject == null || subject.isBlank() ? "Podaci" : subject) + " - " + action;
    }

    // Slobodna putanja: "<stem><ext>", a ako vec postoji "<stem> (2)<ext>", "<stem> (3)<ext>"... - nikad ne pregazi
    private Path uniquePath(Path dir, String stem, String ext) {
        Path candidate = dir.resolve(stem + ext);
        for (int n = 2; Files.exists(candidate); n++) {
            candidate = dir.resolve(stem + " (" + n + ")" + ext);
        }
        return candidate;
    }

    // Desktop na ovoj masini je preusmeren u OneDrive - ako postoji, koristi njega, inace standardnu putanju
    public Path resolveDesktop() {
        Path home = Path.of(System.getProperty("user.home"));
        Path oneDriveDesktop = home.resolve("OneDrive").resolve("Desktop");
        if (Files.isDirectory(oneDriveDesktop)) {
            return oneDriveDesktop;
        }
        return home.resolve("Desktop");
    }

    // Ime dela fajla: bez "_" (postaju razmaci), bez nedozvoljenih znakova, bez visestrukih razmaka
    private String clean(String name) {
        return sanitizeFileName(name);
    }

    private String sanitizeFileName(String name) {
        String cleaned = name.replaceAll("[\\\\/:*?\"<>|_]", " ").replaceAll("\\p{Cntrl}", " ").replaceAll("\\s{2,}", " ").trim();
        if (cleaned.length() > MAX_FILE_NAME_LENGTH) {
            cleaned = cleaned.substring(0, MAX_FILE_NAME_LENGTH);
        }
        return cleaned.isEmpty() ? "rezultat" : cleaned;
    }
}
