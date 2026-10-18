package form;

//Cita jedan prazan (nepopunjen) .docx dokument i vraca njegovu strukturu kao ravnu listu blokova (paragraf ili
//celija tabele), redom kako se javljaju u dokumentu - ovo je "sta korisnik vidi" u Uredjivacu sablona (vidi
//ui/TemplateEditorWindow), umesto da gleda sirovi OOXML. Za svaki blok se predlaze koji DocxFormTemplates.Kind
//bi mogao da odgovara (npr. celija sa crtama -> CELL_REGEX, paragraf sa prazninom ispod -> AFTER_HEADING) -
//ovo su samo PREDLOZI radi lakseg izbora, korisnik uvek moze da izabere drugaciji Kind.
//made by: @seemovitch

import form.DocxFormTemplates.Kind;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import utils.grammarUtils;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

public final class DocumentStructureScanner {

    private DocumentStructureScanner() {
    }

    public enum BlockType { PARAGRAPH, CELL }

    // table/row/col su beznacajni (0) za PARAGRAPH blokove - tekst (anchorText) je i sidro i prikazani sadrzaj.
    // underscoreLinesBelow > 0 znaci "ovo moze biti UNDERSCORE_LINES naslov sa N praznih linija ispod njega".
    public record Block(BlockType type, String text, int table, int row, int col,
                         List<Kind> suggestedKinds, int underscoreLinesBelow) {
    }

    private static final Pattern HAS_UNDERSCORE_RUN = Pattern.compile("_{3,}");
    private static final Pattern IS_UNDERSCORE_LINE = Pattern.compile("^_{3,}$");

    public static List<Block> scan(XWPFDocument doc) {
        List<Block> blocks = new ArrayList<>();
        List<IBodyElement> body = doc.getBodyElements();
        int tableIndex = 0;

        for (int i = 0; i < body.size(); i++) {
            IBodyElement el = body.get(i);
            if (el instanceof XWPFParagraph p) {
                String text = p.getText();
                if (text == null || text.isBlank()) {
                    // Prazan paragraf sam po sebi nije korisno sidro - AFTER_HEADING ga koristi IMPLICITNO
                    // (kao mesto ispod naslova), ne kao sopstveni blok koji korisnik bira
                    continue;
                }
                blocks.add(paragraphBlock(p, text, body, i));
            } else if (el instanceof XWPFTable table) {
                List<XWPFTableRow> rows = table.getRows();
                for (int r = 0; r < rows.size(); r++) {
                    List<XWPFTableCell> cells = rows.get(r).getTableCells();
                    for (int c = 0; c < cells.size(); c++) {
                        String cellText = cells.get(c).getText();
                        blocks.add(cellBlock(cellText == null ? "" : cellText, tableIndex, r, c));
                    }
                }
                tableIndex++;
            }
        }
        return blocks;
    }

    private static Block paragraphBlock(XWPFParagraph p, String text, List<IBodyElement> body, int bodyIndex) {
        List<Kind> suggestions = new ArrayList<>();

        boolean hasUnderscoreInSelf = HAS_UNDERSCORE_RUN.matcher(text).find();
        boolean hasUnderscoreAbove = !hasUnderscoreInSelf && underscoreInPreviousParagraphs(body, bodyIndex, 3);
        boolean hasBlankParagraphBelow = bodyIndex + 1 < body.size() && body.get(bodyIndex + 1) instanceof XWPFParagraph next
                && (next.getText() == null || next.getText().isBlank());
        int underscoreLinesBelow = countUnderscoreParagraphsBelow(body, bodyIndex);
        boolean looksLikeChecklistItem = p.getNumID() != null;

        if (hasUnderscoreInSelf) {
            suggestions.add(Kind.REGEX);
        }
        if (hasUnderscoreAbove) {
            suggestions.add(Kind.UNDERSCORE_ABOVE);
        }
        if (hasBlankParagraphBelow) {
            suggestions.add(Kind.AFTER_HEADING);
        }
        if (underscoreLinesBelow > 0) {
            suggestions.add(Kind.UNDERSCORE_LINES);
        }
        if (looksLikeChecklistItem) {
            suggestions.add(Kind.CHECK);
        }
        // Generički izbori - uvek dostupni za svaki neprazan paragraf, bez obzira na gornje predloge
        suggestions.add(Kind.APPEND);
        suggestions.add(Kind.REPLACE_PARAGRAPH);

        return new Block(BlockType.PARAGRAPH, text, 0, 0, 0, suggestions, underscoreLinesBelow);
    }

    private static Block cellBlock(String text, int table, int row, int col) {
        List<Kind> suggestions = new ArrayList<>();
        boolean hasUnderscore = HAS_UNDERSCORE_RUN.matcher(text).find();
        boolean looksLikeYesNo = containsWord(text, "da") && containsWord(text, "ne");

        if (hasUnderscore) {
            suggestions.add(Kind.CELL_REGEX);
        }
        if (looksLikeYesNo) {
            suggestions.add(Kind.CELL_YESNO);
        }
        if (!text.isBlank()) {
            suggestions.add(Kind.CELL_APPEND);
        }
        suggestions.add(Kind.CELL);

        return new Block(BlockType.CELL, text, table, row, col, suggestions, 0);
    }

    // Radi na oba pisma - "Да   Не" i "Da   Ne" oba prepoznaju CELL_YESNO (cirilica se prvo svodi na latinicu)
    private static boolean containsWord(String text, String word) {
        String latin = grammarUtils.isCyrillic(text) ? grammarUtils.cyrToLat(text) : text;
        return java.util.regex.Pattern.compile("(?i)\\b" + word + "\\b").matcher(latin).find();
    }

    private static boolean underscoreInPreviousParagraphs(List<IBodyElement> body, int bodyIndex, int lookBack) {
        int checked = 0;
        for (int j = bodyIndex - 1; j >= 0 && checked < lookBack; j--) {
            if (body.get(j) instanceof XWPFParagraph prev) {
                String prevText = prev.getText();
                if (prevText != null && HAS_UNDERSCORE_RUN.matcher(prevText).find()) {
                    return true;
                }
                checked++;
            }
        }
        return false;
    }

    private static int countUnderscoreParagraphsBelow(List<IBodyElement> body, int bodyIndex) {
        int count = 0;
        for (int j = bodyIndex + 1; j < body.size(); j++) {
            if (!(body.get(j) instanceof XWPFParagraph next)) {
                break;
            }
            String nextText = next.getText();
            if (nextText != null && IS_UNDERSCORE_LINE.matcher(nextText.trim()).matches()) {
                count++;
            } else if (nextText == null || nextText.isBlank()) {
                // prazan paragraf izmedju naslova i linija se preskace, ne prekida brojanje
                continue;
            } else {
                break;
            }
        }
        return count;
    }
}
