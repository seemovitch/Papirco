package parser;

//Parsira Excel dokumente (.xls / .xlsx) u DocumentData
//made by: @seemovitch

import model.Document;
import model.DocumentData;
import model.TableData;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.ss.usermodel.WorkbookFactory;

import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class ExcelParser {

    // Faza 2 (izmereno): ucitavanje celog .xlsx-a u memoriju (WorkbookFactory) za 100.000 redova (fajl 4 MB) trazi vise
    // od 512 MB memorije, a 300.000 redova POI odbija ("maximum length for this record type"). Veci .xlsx se zato cita
    // TOKOM citanja fajla (XSSFReader + SAX, deo poi-ooxml), red po red - memorija raste samo sa podacima.
    // Mali fajlovi ostaju na starom putu jer stari put prikazuje formulu kao tekst formule, a citanje u toku kao
    // izracunatu vrednost; za velike izvoze podataka je izracunata vrednost i ono sto korisnik vidi u Excel-u.
    public static final long STREAMING_FROM_BYTES = 1024L * 1024;
    // Najveci fajl koji se prihvata - veci daje razumljivu poruku umesto da program ostane bez memorije
    public static final long MAX_FILE_BYTES = 100L * 1024 * 1024;

    public DocumentData parse(Document document) throws IOException {
        java.io.File file = new java.io.File(document.getDocumentPath());
        long size = file.length();
        if (size > MAX_FILE_BYTES) {
            throw new IOException("fajl je prevelik (" + size / (1024 * 1024) + " MB, najviše "
                    + MAX_FILE_BYTES / (1024 * 1024) + " MB) - podeli ga na manje fajlove ili izbaci nepotrebne listove");
        }
        if (size >= STREAMING_FROM_BYTES && isXlsx(file)) {
            return parseStreaming(file);
        }
        return parseWhole(file);
    }

    // Stari put: ceo fajl u memoriji (i za .xls)
    DocumentData parseWhole(java.io.File file) throws IOException {
        try (InputStream inputStream = new FileInputStream(file);
             Workbook workbook = open(inputStream)) {

            List<TableData> tables = new ArrayList<>();
            for (Sheet sheet : workbook) {
                if (isAuxiliarySheet(sheet.getSheetName())) {
                    continue;
                }
                TableData table = parseSheet(sheet);
                if (table != null && tables.stream().noneMatch(t -> isTransliteratedCopy(t, table))) {
                    tables.add(table);
                }
            }
            return new DocumentData(tables, "");
        }
    }

    // Poruke biblioteke POI su na engleskom i tehnicke ("unsupported file type: UNKNOWN") - korisnik dobija razlog
    // na srpskom, a original ostaje u dnevniku gresaka (kao uzrok)
    private static Workbook open(InputStream in) throws IOException {
        try {
            return WorkbookFactory.create(in);
        } catch (org.apache.poi.EncryptedDocumentException e) {
            throw new IOException("Excel fajl je zaštićen lozinkom - sačuvaj ga bez lozinke pa ga učitaj ponovo", e);
        } catch (IOException | RuntimeException e) {
            throw new IOException("fajl nije ispravan Excel dokument (oštećen je ili ima pogrešnu ekstenziju)", e);
        }
    }

    // .xlsx je ZIP ("PK"), .xls je stari binarni format koji se uvek cita celim
    private static boolean isXlsx(java.io.File file) throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            byte[] head = in.readNBytes(2);
            return head.length == 2 && head[0] == 'P' && head[1] == 'K';
        }
    }

    // Citanje .xlsx-a u toku: isti listovi, isto preskakanje pomocnih listova i latinicnih kopija, isti format brojeva
    // (DataFormatter sa Locale.ROOT); prvi red lista je zaglavlje, prazni redovi se preskacu
    DocumentData parseStreaming(java.io.File file) throws IOException {
        try (org.apache.poi.openxml4j.opc.OPCPackage pkg = org.apache.poi.openxml4j.opc.OPCPackage.open(file,
                org.apache.poi.openxml4j.opc.PackageAccess.READ)) {
            org.apache.poi.xssf.eventusermodel.XSSFReader reader = new org.apache.poi.xssf.eventusermodel.XSSFReader(pkg);
            org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable strings =
                    new org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable(pkg, false);
            org.apache.poi.xssf.model.StylesTable styles = reader.getStylesTable();
            DataFormatter formatter = new DataFormatter(Locale.ROOT);
            org.apache.poi.xssf.eventusermodel.XSSFReader.SheetIterator sheets =
                    (org.apache.poi.xssf.eventusermodel.XSSFReader.SheetIterator) reader.getSheetsData();
            List<TableData> tables = new ArrayList<>();
            while (sheets.hasNext()) {
                try (InputStream sheet = sheets.next()) {
                    if (isAuxiliarySheet(sheets.getSheetName())) {
                        continue;
                    }
                    RowCollector rows = new RowCollector();
                    org.xml.sax.XMLReader xml = org.apache.poi.util.XMLHelper.newXMLReader();
                    xml.setContentHandler(new org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler(
                            styles, null, strings, rows, formatter, false));
                    xml.parse(new org.xml.sax.InputSource(sheet));
                    TableData table = rows.table();
                    if (table != null && tables.stream().noneMatch(t -> isTransliteratedCopy(t, table))) {
                        tables.add(table);
                    }
                }
            }
            return new DocumentData(tables, "");
        } catch (org.apache.poi.openxml4j.exceptions.OpenXML4JException | org.xml.sax.SAXException
                 | javax.xml.parsers.ParserConfigurationException e) {
            throw new IOException("Excel fajl nije ispravan: " + e.getMessage(), e);
        }
    }

    // Skuplja redove lista: prvi red koji postoji u listu je zaglavlje (kao sheet.getFirstRowNum() na starom putu)
    private static final class RowCollector implements org.apache.poi.xssf.eventusermodel.XSSFSheetXMLHandler.SheetContentsHandler {
        private List<String> headers;
        private final List<List<String>> rows = new ArrayList<>();
        private List<String> current;

        @Override
        public void startRow(int rowNum) {
            current = new ArrayList<>();
        }

        @Override
        public void endRow(int rowNum) {
            if (headers == null) {
                headers = current;
            } else if (current.stream().anyMatch(v -> !v.isEmpty())) {
                rows.add(current);
            }
        }

        @Override
        public void cell(String ref, String value, org.apache.poi.xssf.usermodel.XSSFComment comment) {
            int col = ref == null ? current.size() : new org.apache.poi.ss.util.CellReference(ref).getCol();
            while (current.size() < col) {
                current.add("");
            }
            current.add(value == null ? "" : value);
        }

        TableData table() {
            return headers == null ? null : new TableData(headers, rows);
        }
    }

    // Listovi sa opisom kolona, izvorima i napomenama nisu podaci - ne smeju da se pretrazuju kao podaci
    private static boolean isAuxiliarySheet(String name) {
        String n = utils.grammarUtils.normalizeForMatch(name == null ? "" : name).toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        return n.startsWith("opis") || n.startsWith("izvori") || n.startsWith("napomen") || n.startsWith("legenda")
                || n.startsWith("readme") || n.startsWith("polje u obrazc") || n.startsWith("uputstvo");
    }

    // List koji je samo latinicna kopija cirilicnog (ista zaglavlja i broj redova, skoro sve celije iste nakon transliteracije;
    // ne mora biti savrseno - "inox"/"inoks", "MW"/"MV"): bez ovoga bi svaki red bio pronadjen dvaput
    private static boolean isTransliteratedCopy(TableData original, TableData other) {
        if (original.getRows().size() != other.getRows().size() || original.getHeaders().size() != other.getHeaders().size()
                || original.getRows().isEmpty()) {
            return false;
        }
        int same = 0;
        int total = 0;
        for (int r = 0; r < original.getRows().size(); r++) {
            List<String> a = original.getRows().get(r);
            List<String> b = other.getRows().get(r);
            for (int c = 0; c < Math.max(a.size(), b.size()); c++) {
                String x = c < a.size() ? a.get(c) : "";
                String y = c < b.size() ? b.get(c) : "";
                if (x.isBlank() && y.isBlank()) {
                    continue;
                }
                total++;
                if (utils.grammarUtils.cyrToLat(x).equalsIgnoreCase(utils.grammarUtils.cyrToLat(y))) {
                    same++;
                }
            }
        }
        return total > 0 && same >= 0.9 * total;
    }
    private TableData parseSheet(Sheet sheet) {
        int firstRowNum = sheet.getFirstRowNum();
        int lastRowNum = sheet.getLastRowNum();
        if (firstRowNum < 0 || firstRowNum > lastRowNum) {
            return null;
        }

        // Fiksan locale: bez njega se brojevi ispisuju po jeziku sistema ("5.000,00" na srpskom Windows-u, "5,000.00"
        // na engleskom), pa bi ista tabela na drugom racunaru davala drugacije vrednosti celija
        DataFormatter formatter = new DataFormatter(Locale.ROOT);
        List<String> headers = readRow(sheet.getRow(firstRowNum), formatter);

        List<List<String>> rows = new ArrayList<>();
        for (int r = firstRowNum + 1; r <= lastRowNum; r++) {
            List<String> values = readRow(sheet.getRow(r), formatter);
            if (isBlankRow(values)) {
                continue;
            }
            rows.add(values);
        }

        return new TableData(headers, rows);
    }

    private List<String> readRow(Row row, DataFormatter formatter) {
        List<String> values = new ArrayList<>();
        if (row == null) {
            return values;
        }
        for (int c = 0; c < row.getLastCellNum(); c++) {
            Cell cell = row.getCell(c, Row.MissingCellPolicy.RETURN_BLANK_AS_NULL);
            values.add(cell == null ? "" : formatter.formatCellValue(cell));
        }
        return values;
    }

    private boolean isBlankRow(List<String> values) {
        for (String value : values) {
            if (!value.isEmpty()) {
                return false;
            }
        }
        return true;
    }
}
