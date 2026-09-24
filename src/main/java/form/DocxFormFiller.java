package form;

//Upisuje vrednosti u Word obrasce cije se "polje" ne oznacava sa ___ nego polozajem u dokumentu (vidi DocxFormTemplates):
//prazna celija pored naslova, prazan red ispod naslova, crta za popunjavanje, kucica (sa ☒), "Da / Ne".
//made by: @seemovitch

import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.UnderlinePatterns;
import org.apache.poi.xwpf.usermodel.XWPFAbstractNum;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFNum;
import org.apache.poi.xwpf.usermodel.XWPFNumbering;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import org.apache.xmlbeans.XmlCursor;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTAbstractNum;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTFonts;
import org.openxmlformats.schemas.wordprocessingml.x2006.main.CTLvl;
import utils.grammarUtils;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DocxFormFiller {

    private DocxFormFiller() {
    }

    // Upisuje vrednosti (label polja -> vrednost) u dokument prema definiciji; vraca true ako je bar jedno polje upisano
    public static boolean fill(XWPFDocument doc, List<DocxFormTemplates.Field> fields, Map<String, String> values) {
        boolean any = false;
        BigInteger[] checkedNumId = {null};
        for (DocxFormTemplates.Field f : fields) {
            String value = values.get(f.label());
            if (value == null || value.isBlank()) {
                continue;
            }
            // vrednost prati pismo obrasca (cirilicni obrazac dobija cirilicu, i obrnuto)
            String scripted = matchScript(doc, value);
            boolean done;
            try {
                done = apply(doc, f, scripted, checkedNumId);
            } catch (RuntimeException e) {
                done = false;
            }
            any |= done;
        }
        return any;
    }

    // ---------------------------------------------------------------------------------------------------------------

    private static boolean apply(XWPFDocument doc, DocxFormTemplates.Field f, String value, BigInteger[] checkedNumId) {
        switch (f.kind()) {
            case CELL: {
                XWPFTableCell cell = cell(doc, f.table(), f.row(), f.col());
                if (cell == null) {
                    return false;
                }
                setCellText(cell, value, fontSource(cell, cell(doc, f.table(), f.row(), 0)));
                return true;
            }
            case CELL_APPEND: {
                XWPFTableCell cell = cell(doc, f.table(), f.row(), f.col());
                if (cell == null) {
                    return false;
                }
                XWPFParagraph p = lastParagraph(cell);
                appendRun(p, " " + value, fontOf(p));
                return true;
            }
            case CELL_REGEX: {
                XWPFTableCell cell = cell(doc, f.table(), f.row(), f.col());
                if (cell == null) {
                    return false;
                }
                for (XWPFParagraph p : cell.getParagraphs()) {
                    if (replaceRegex(p, f.pattern(), value)) {
                        return true;
                    }
                }
                return false;
            }
            case CELL_YESNO: {
                XWPFTableCell cell = cell(doc, f.table(), f.row(), f.col());
                if (cell == null) {
                    return false;
                }
                return markYesNo(cell, value);
            }
            case APPEND: {
                XWPFParagraph p = findParagraph(doc, f.text());
                if (p == null) {
                    return false;
                }
                String sep = p.getText().endsWith(" ") ? "" : " ";
                appendRun(p, sep + value, fontOf(p));
                return true;
            }
            case AFTER_HEADING: {
                return insertAfterHeading(doc, f.text(), value);
            }
            case REGEX: {
                XWPFParagraph p = findParagraph(doc, f.text());
                return p != null && replaceRegex(p, f.pattern(), value);
            }
            case UNDERSCORE_ABOVE: {
                XWPFParagraph label = findParagraph(doc, f.text());
                if (label == null) {
                    return false;
                }
                List<XWPFParagraph> all = doc.getParagraphs();
                int i = all.indexOf(label);
                for (int k = i - 1; k >= 0 && k >= i - 3; k--) {
                    if (replaceRegex(all.get(k), "_{3,}", value)) {
                        return true;
                    }
                }
                return false;
            }
            case UNDERSCORE_LINES: {
                return fillLines(doc, f.text(), f.count(), value);
            }
            case CHECK: {
                if (!isChecked(value)) {
                    return false;
                }
                XWPFParagraph p = findParagraph(doc, f.text());
                if (p == null) {
                    return false;
                }
                markChecked(doc, p, checkedNumId);
                return true;
            }
            case REPLACE_PARAGRAPH: {
                XWPFParagraph p = findParagraph(doc, f.text());
                if (p == null) {
                    return false;
                }
                setParagraphText(p, value, fontOf(p));
                return true;
            }
            default:
                return false;
        }
    }

    // ---- pronalazenje --------------------------------------------------------------------------------------------

    private static String norm(String s) {
        return s == null ? "" : grammarUtils.normalizeForMatch(s).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    private static XWPFParagraph findParagraph(XWPFDocument doc, String startsWith) {
        String wanted = norm(startsWith);
        for (XWPFParagraph p : doc.getParagraphs()) {
            if (norm(p.getText()).startsWith(wanted)) {
                return p;
            }
        }
        return null;
    }

    private static XWPFTableCell cell(XWPFDocument doc, int t, int r, int c) {
        List<XWPFTable> tables = doc.getTables();
        if (t >= tables.size()) {
            return null;
        }
        List<XWPFTableRow> rows = tables.get(t).getRows();
        if (r >= rows.size()) {
            return null;
        }
        List<XWPFTableCell> cells = rows.get(r).getTableCells();
        return c < cells.size() ? cells.get(c) : null;
    }

    private static XWPFParagraph lastParagraph(XWPFTableCell cell) {
        List<XWPFParagraph> ps = cell.getParagraphs();
        return ps.get(ps.size() - 1);
    }

    // ---- pisanje -------------------------------------------------------------------------------------------------

    private record Font(String family, int size) {
    }

    private static Font fontOf(XWPFParagraph p) {
        for (XWPFRun r : p.getRuns()) {
            if (r.getFontFamily() != null || r.getFontSize() > 0) {
                return new Font(r.getFontFamily(), r.getFontSize());
            }
        }
        return new Font(null, -1);
    }

    // Font vrednosti = font teksta u celiji sa naslovom (ista tabela, isti red) - da upisano izgleda kao ostatak obrasca
    private static Font fontSource(XWPFTableCell target, XWPFTableCell labelCell) {
        if (labelCell != null) {
            Font f = fontOf(labelCell.getParagraphs().get(0));
            if (f.family() != null || f.size() > 0) {
                return f;
            }
        }
        return fontOf(target.getParagraphs().get(0));
    }

    private static void applyFont(XWPFRun run, Font font) {
        if (font.family() != null) {
            run.setFontFamily(font.family());
        }
        if (font.size() > 0) {
            run.setFontSize(font.size());
        }
    }

    // tekst sa \t i \n u jedan run (tabulator i novi red se pisu kao Word elementi, ne kao znakovi)
    private static void writeText(XWPFRun run, String text) {
        String[] lines = text.split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            if (i > 0) {
                run.addBreak();
            }
            String[] parts = lines[i].split("\t", -1);
            for (int j = 0; j < parts.length; j++) {
                if (j > 0) {
                    run.addTab();
                }
                if (!parts[j].isEmpty()) {
                    run.setText(parts[j], run.getCTR().sizeOfTArray());
                }
            }
        }
    }

    private static void appendRun(XWPFParagraph p, String text, Font font) {
        XWPFRun run = p.createRun();
        applyFont(run, font);
        writeText(run, text);
    }

    private static void clearRuns(XWPFParagraph p) {
        for (int i = p.getRuns().size() - 1; i >= 0; i--) {
            p.removeRun(i);
        }
    }

    private static void setParagraphText(XWPFParagraph p, String text, Font font) {
        clearRuns(p);
        appendRun(p, text, font);
    }

    private static void setCellText(XWPFTableCell cell, String text, Font font) {
        XWPFParagraph p = cell.getParagraphs().get(0);
        setParagraphText(p, text, font);
    }

    private static boolean replaceRegex(XWPFParagraph p, String regex, String value) {
        String text = p.getText();
        Matcher m = Pattern.compile(regex).matcher(text);
        if (!m.find()) {
            return false;
        }
        Font font = fontOf(p);
        setParagraphText(p, text.substring(0, m.start()) + value + text.substring(m.end()), font);
        return true;
    }

    // Vrednost ispod naslova: prvi PRAZAN paragraf posle naslova; ako ga nema, nov paragraf odmah ispod naslova
    private static boolean insertAfterHeading(XWPFDocument doc, String headingStart, String value) {
        XWPFParagraph heading = findParagraph(doc, headingStart);
        if (heading == null) {
            return false;
        }
        Font font = fontOf(heading);
        Font plain = new Font(font.family(), font.size());
        List<IBodyElement> body = doc.getBodyElements();
        int at = body.indexOf(heading);
        if (at >= 0 && at + 1 < body.size() && body.get(at + 1) instanceof XWPFParagraph next && next.getText().isBlank()) {
            setParagraphText(next, value, plain);
            return true;
        }
        XmlCursor cursor = heading.getCTP().newCursor();
        cursor.toEndToken();
        cursor.toNextToken();
        XWPFParagraph created = doc.insertNewParagraph(cursor);
        cursor.dispose();
        if (created == null) {
            return false;
        }
        setParagraphText(created, value, plain);
        return true;
    }

    // "Овај захтев се односи на следеће информације:" pa 4 reda "_____": tekst se raspodeljuje po recima (~72 slova po redu)
    private static boolean fillLines(XWPFDocument doc, String headingStart, int count, String value) {
        XWPFParagraph heading = findParagraph(doc, headingStart);
        if (heading == null) {
            return false;
        }
        List<XWPFParagraph> all = doc.getParagraphs();
        int i = all.indexOf(heading);
        List<XWPFParagraph> lines = new ArrayList<>();
        for (int k = i + 1; k < all.size() && lines.size() < count; k++) {
            if (all.get(k).getText().trim().matches("_{5,}")) {
                lines.add(all.get(k));
            } else if (!lines.isEmpty()) {
                break;
            }
        }
        if (lines.isEmpty()) {
            return false;
        }
        int width = 72;
        List<String> chunks = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String word : value.replace("\n", " ").split("\\s+")) {
            if (cur.length() > 0 && cur.length() + 1 + word.length() > width) {
                chunks.add(cur.toString());
                cur = new StringBuilder();
            }
            if (cur.length() > 0) {
                cur.append(' ');
            }
            cur.append(word);
        }
        if (cur.length() > 0) {
            chunks.add(cur.toString());
        }
        // ako je teksta vise nego redova, sve preostalo ide u poslednji red
        while (chunks.size() > lines.size()) {
            String last = chunks.remove(chunks.size() - 1);
            chunks.set(chunks.size() - 1, chunks.get(chunks.size() - 1) + " " + last);
        }
        for (int k = 0; k < lines.size(); k++) {
            if (k < chunks.size()) {
                setParagraphText(lines.get(k), chunks.get(k), fontOf(lines.get(k)));
            }
        }
        return true;
    }

    // "Да        Не" -> izabrana opcija podebljana i podvucena (kao "zaokruzeno"), druga obicna
    private static boolean markYesNo(XWPFTableCell cell, String value) {
        String v = norm(value);
        boolean yes = v.equals("da") || v.equals("yes") || v.equals("true") || v.equals("1");
        boolean no = v.equals("ne") || v.equals("no") || v.equals("false") || v.equals("0");
        if (!yes && !no) {
            return false;
        }
        XWPFParagraph p = cell.getParagraphs().get(0);
        Font font = fontOf(p);
        String text = p.getText();
        String yesWord = grammarUtils.isCyrillic(text) ? "Да" : "Da";
        String noWord = grammarUtils.isCyrillic(text) ? "Не" : "Ne";
        clearRuns(p);
        XWPFRun r1 = p.createRun();
        applyFont(r1, font);
        r1.setText(yesWord);
        r1.setBold(yes);
        r1.setUnderline(yes ? UnderlinePatterns.SINGLE : UnderlinePatterns.NONE);
        XWPFRun gap = p.createRun();
        applyFont(gap, font);
        gap.setText("                ");
        XWPFRun r2 = p.createRun();
        applyFont(r2, font);
        r2.setText(noWord);
        r2.setBold(no);
        r2.setUnderline(no ? UnderlinePatterns.SINGLE : UnderlinePatterns.NONE);
        return true;
    }

    // ---- kucice ("☐" iz numeracije liste) -> "☒" ---------------------------------------------------------------------

    private static boolean isChecked(String value) {
        String v = norm(value);
        return !v.isEmpty() && !v.equals("ne") && !v.equals("no") && !v.equals("0") && !v.equals("false") && !v.equals("-");
    }

    // Kucica je znak liste (numeracije), pa se paragrafu dodeljuje kopija numeracije sa znakom ☒ (ista za sve cekirane
    // paragrafe istog dokumenta); ako paragraf nema numeraciju, ispred teksta se upisuje "☒ "
    private static void markChecked(XWPFDocument doc, XWPFParagraph p, BigInteger[] cache) {
        try {
            BigInteger current = p.getNumID();
            XWPFNumbering numbering = doc.getNumbering();
            if (current != null && numbering != null) {
                if (cache[0] == null) {
                    XWPFNum num = numbering.getNum(current);
                    BigInteger absId = num.getCTNum().getAbstractNumId().getVal();
                    XWPFAbstractNum abs = numbering.getAbstractNum(absId);
                    CTAbstractNum copy = (CTAbstractNum) abs.getCTAbstractNum().copy();
                    CTLvl lvl = copy.getLvlArray(0);
                    lvl.getLvlText().setVal("☒");
                    CTFonts fonts = lvl.isSetRPr() ? (lvl.getRPr().sizeOfRFontsArray() > 0 ? lvl.getRPr().getRFontsArray(0) : lvl.getRPr().addNewRFonts())
                            : lvl.addNewRPr().addNewRFonts();
                    fonts.setAscii("Segoe UI Symbol");
                    fonts.setHAnsi("Segoe UI Symbol");
                    fonts.setCs("Segoe UI Symbol");
                    // nov, jedinstven id (kopija inace nosi id originala pa bi se dve liste stopile)
                    BigInteger freeId = BigInteger.ZERO;
                    while (numbering.getAbstractNum(freeId) != null) {
                        freeId = freeId.add(BigInteger.ONE);
                    }
                    copy.setAbstractNumId(freeId);
                    if (copy.isSetNsid()) {
                        copy.unsetNsid();
                    }
                    BigInteger newAbs = numbering.addAbstractNum(new XWPFAbstractNum(copy));
                    cache[0] = numbering.addNum(newAbs);
                }
                p.setNumID(cache[0]);
                return;
            }
        } catch (RuntimeException e) {
            // pada se na tekstualnu oznaku ispod
        }
        List<XWPFRun> runs = p.getRuns();
        String text = p.getText();
        Font font = fontOf(p);
        setParagraphText(p, "☒ " + text, font);
    }

    // ---- pismo ---------------------------------------------------------------------------------------------------

    private static String matchScript(XWPFDocument doc, String value) {
        boolean cyrillicForm = false;
        int seen = 0;
        for (XWPFParagraph p : doc.getParagraphs()) {
            if (!p.getText().isBlank()) {
                if (grammarUtils.isCyrillic(p.getText())) {
                    cyrillicForm = true;
                    break;
                }
                if (++seen > 8) {
                    break;
                }
            }
        }
        if (cyrillicForm) {
            // brojevi, datumi i oznake (cifre, X, e-mail...) ostaju kakvi jesu; tekst ide na cirilicu
            return grammarUtils.isCyrillic(value) || value.matches("[^\\p{L}]*") || value.contains("@") ? value : grammarUtils.latToCyr(value);
        }
        return grammarUtils.isCyrillic(value) ? grammarUtils.cyrToLat(value) : value;
    }
}
