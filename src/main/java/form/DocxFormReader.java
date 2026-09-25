package form;

//Cita vrednosti IZ vec popunjenog Word obrasca - inverz od DocxFormFiller (koje polje ide gde je definisano u
//DocxFormTemplates ostaje isto, samo se umesto UPISA radi CITANJE). Radi tako sto POPUNJEN dokument poredi sa
//NJEGOVIM ORIGINALNIM (praznim) sablonom na istoj poziciji - razlika izmedju njih JESTE upisana vrednost. Ovo je
//neophodno jer, npr., CELL_APPEND/CELL_REGEX/APPEND/REGEX samo NADOVEZUJU ili DELIMICNO menjaju postojeci tekst
//(ne moze se, gledajuci samo popunjen fajl, znati gde se zavrsava "stalni" tekst obrasca a gde pocinje upisana
//vrednost bez originala za poredjenje). Sidra (tekst po kome se paragraf/red trazi) se u OBA dokumenta traze
//NEZAVISNO (ne po fiksnoj poziciji) - tako i ranija umetanja (npr. AFTER_HEADING) u drugim poljima ne pomeraju
//pogresno redove za sledeca polja. Koristi se za "spoji vise popunjenih primeraka istog obrasca u Excel".
//made by: @seemovitch

import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;
import utils.grammarUtils;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class DocxFormReader {

    private DocxFormReader() {
    }

    // Cita SVA polja iz "filled" (popunjen primerak), porede'ci sa "original" (prazan sablon) - vraca labela->
    // vrednost, izostavljajuci polja koja u ovom primerku nisu popunjena (isti dogovor kao vrednosti iz baze
    // svugde drugde u projektu: prazno polje se ne stavlja u mapu)
    public static Map<String, String> read(XWPFDocument original, XWPFDocument filled, List<DocxFormTemplates.Field> fields) {
        Map<String, String> values = new LinkedHashMap<>();
        for (DocxFormTemplates.Field f : fields) {
            String v;
            try {
                v = readField(original, filled, f);
            } catch (RuntimeException e) {
                v = null;
            }
            if (v != null && !v.isBlank()) {
                values.put(f.label(), v.trim());
            }
        }
        return values;
    }

    // Prepoznaje KOM od ugradjenih obrazaca (DocxFormTemplates) najvise odgovara dati dokument - preko istih
    // sidara (tekst pasusa, tabela/red/kolona) koje definicija navodi, bez obzira da li je dokument prazan ili
    // vec popunjen (sidra prezivljavaju popunjavanje, sem kod REPLACE_PARAGRAPH - zato se toleriše manji broj
    // promasaja). Vraca null ako nijedan poznat obrazac ne odgovara dovoljno dobro (prag 70%).
    public static String detectTemplate(XWPFDocument doc) {
        String best = null;
        double bestScore = 0;
        for (String fileName : DocxFormTemplates.knownFileNames()) {
            if (!fileName.endsWith(".docx")) {
                continue;
            }
            double score = scoreMatch(doc, DocxFormTemplates.forFile(fileName));
            if (score > bestScore) {
                bestScore = score;
                best = fileName;
            }
        }
        return bestScore >= 0.7 ? best : null;
    }

    private static double scoreMatch(XWPFDocument doc, DocxFormTemplates.Definition def) {
        int total = 0;
        int hit = 0;
        for (DocxFormTemplates.Field f : def.fields()) {
            total++;
            boolean ok = f.text() != null ? findParagraph(doc, f.text()) != null : cell(doc, f.table(), f.row(), f.col()) != null;
            if (ok) {
                hit++;
            }
        }
        return total == 0 ? 0 : hit / (double) total;
    }

    // ---------------------------------------------------------------------------------------------------------------

    private static String readField(XWPFDocument original, XWPFDocument filled, DocxFormTemplates.Field f) {
        switch (f.kind()) {
            case CELL: {
                XWPFTableCell oc = cell(original, f.table(), f.row(), f.col());
                XWPFTableCell fc = cell(filled, f.table(), f.row(), f.col());
                if (oc == null || fc == null) {
                    return null;
                }
                String ot = oc.getParagraphs().get(0).getText();
                String ft = fc.getParagraphs().get(0).getText();
                return ft.equals(ot) ? null : ft;
            }
            case CELL_APPEND: {
                XWPFTableCell oc = cell(original, f.table(), f.row(), f.col());
                XWPFTableCell fc = cell(filled, f.table(), f.row(), f.col());
                if (oc == null || fc == null) {
                    return null;
                }
                return diffPrefix(lastParagraphText(oc), lastParagraphText(fc));
            }
            case CELL_REGEX: {
                XWPFTableCell oc = cell(original, f.table(), f.row(), f.col());
                XWPFTableCell fc = cell(filled, f.table(), f.row(), f.col());
                if (oc == null || fc == null) {
                    return null;
                }
                List<XWPFParagraph> ops = oc.getParagraphs();
                List<XWPFParagraph> fps = fc.getParagraphs();
                for (int i = 0; i < ops.size() && i < fps.size(); i++) {
                    String v = diffRegex(ops.get(i).getText(), fps.get(i).getText(), f.pattern());
                    if (v != null) {
                        return v;
                    }
                }
                return null;
            }
            case CELL_YESNO: {
                XWPFTableCell fc = cell(filled, f.table(), f.row(), f.col());
                if (fc == null || fc.getParagraphs().isEmpty()) {
                    return null;
                }
                for (XWPFRun r : fc.getParagraphs().get(0).getRuns()) {
                    if (!r.isBold()) {
                        continue;
                    }
                    String t = norm(r.getText(0));
                    if (t.equals("da")) {
                        return "Da";
                    }
                    if (t.equals("ne")) {
                        return "Ne";
                    }
                }
                return null;
            }
            case APPEND: {
                XWPFParagraph op = findParagraph(original, f.text());
                XWPFParagraph fp = findParagraphFilled(original, op, filled, f.text());
                if (op == null || fp == null) {
                    return null;
                }
                return diffPrefix(op.getText(), fp.getText());
            }
            case AFTER_HEADING: {
                XWPFParagraph oh = findParagraph(original, f.text());
                XWPFParagraph fh = findParagraphFilled(original, oh, filled, f.text());
                if (oh == null || fh == null) {
                    return null;
                }
                String ot = nextParagraphText(original, oh);
                String ft = nextParagraphText(filled, fh);
                if (ft == null) {
                    return null;
                }
                return (ot != null && ot.equals(ft)) ? null : ft;
            }
            case REGEX: {
                XWPFParagraph op = findParagraph(original, f.text());
                XWPFParagraph fp = findParagraphFilled(original, op, filled, f.text());
                if (op == null || fp == null) {
                    return null;
                }
                return diffRegex(op.getText(), fp.getText(), f.pattern());
            }
            case UNDERSCORE_ABOVE: {
                XWPFParagraph ol = findParagraph(original, f.text());
                XWPFParagraph fl = findParagraphFilled(original, ol, filled, f.text());
                if (ol == null || fl == null) {
                    return null;
                }
                List<XWPFParagraph> oall = original.getParagraphs();
                List<XWPFParagraph> fall = filled.getParagraphs();
                int oi = oall.indexOf(ol);
                int fi = fall.indexOf(fl);
                for (int k = 1; k <= 3 && oi - k >= 0 && fi - k >= 0; k++) {
                    String v = diffRegex(oall.get(oi - k).getText(), fall.get(fi - k).getText(), "_{3,}");
                    if (v != null) {
                        return v;
                    }
                }
                return null;
            }
            case UNDERSCORE_LINES: {
                XWPFParagraph oh = findParagraph(original, f.text());
                XWPFParagraph fh = findParagraphFilled(original, oh, filled, f.text());
                if (oh == null || fh == null) {
                    return null;
                }
                List<XWPFParagraph> oall = original.getParagraphs();
                List<XWPFParagraph> fall = filled.getParagraphs();
                int oi = oall.indexOf(oh);
                int fi = fall.indexOf(fh);
                java.util.List<Integer> offsets = new java.util.ArrayList<>();
                for (int k = oi + 1; k < oall.size() && offsets.size() < f.count(); k++) {
                    if (oall.get(k).getText().trim().matches("_{5,}")) {
                        offsets.add(k - oi);
                    } else if (!offsets.isEmpty()) {
                        break;
                    }
                }
                if (offsets.isEmpty()) {
                    return null;
                }
                StringBuilder sb = new StringBuilder();
                for (int off : offsets) {
                    int fidx = fi + off;
                    if (fidx < 0 || fidx >= fall.size()) {
                        continue;
                    }
                    String t = fall.get(fidx).getText().trim();
                    if (!t.isEmpty() && !t.matches("_{5,}")) {
                        if (sb.length() > 0) {
                            sb.append(' ');
                        }
                        sb.append(t);
                    }
                }
                return sb.length() == 0 ? null : sb.toString();
            }
            case CHECK: {
                XWPFParagraph op = findParagraph(original, f.text());
                XWPFParagraph fp = findParagraphFilled(original, op, filled, f.text());
                if (op == null || fp == null) {
                    return null;
                }
                // Cekirano polje dobija NOVU (drugaciju) numeraciju od originala (vidi DocxFormFiller.markChecked);
                // fallback (paragraf bez numeracije) upisuje "☒ " na pocetak teksta
                BigInteger onum = op.getNumID();
                BigInteger fnum = fp.getNumID();
                boolean checkedViaNum = fnum != null && !fnum.equals(onum);
                boolean checkedViaPrefix = !checkedViaNum && fp.getText().startsWith("☒");
                return (checkedViaNum || checkedViaPrefix) ? "Da" : null;
            }
            case REPLACE_PARAGRAPH: {
                // Ceo paragraf (ukljucujuci samo sidro) je zamenjen, pa se u POPUNJENOM dokumentu vise ne moze naci
                // po tekstu sidra - trazi se na ISTOJ apsolutnoj poziciji kao u originalu
                XWPFParagraph op = findParagraph(original, f.text());
                if (op == null) {
                    return null;
                }
                int oi = original.getParagraphs().indexOf(op);
                List<XWPFParagraph> fall = filled.getParagraphs();
                if (oi < 0 || oi >= fall.size()) {
                    return null;
                }
                String ot = op.getText();
                String ft = fall.get(oi).getText();
                return ft.equals(ot) ? null : ft;
            }
            default:
                return null;
        }
    }

    // ---- pomocno (isto ponasanje kao odgovarajuce funkcije u DocxFormFiller, radi TACNO istog pronalazenja) -------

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

    // Isto, ali za PRAVI (popunjen) dokument - neka sidra (npr. "У _" za "mesto") NAMERNO obuhvataju deo prazne
    // linije, pa posle popunjavanja vise ne postoje doslovno u tekstu (crta je zamenjena vrednoscu). Ako puno
    // sidro ne uspe (tekst vise ne pocinje istim nizom karaktera), trazi se PARAGRAF NA ISTOJ APSOLUTNOJ POZICIJI
    // kao odgovarajuci paragraf u originalu (isti princip kao REPLACE_PARAGRAPH) - popunjavanje ne dodaje/uklanja
    // paragrafe, samo menja tekst unutar njih, pa je pozicija pouzdan oslonac. Skidanje zavrsnih crta/razmaka sa
    // sidra NIJE dovoljno samo po sebi (npr. "У _" -> "У" je prekratko i moze pogoditi pogresan, raniji paragraf
    // koji slucajno pocinje istim slovom).
    private static XWPFParagraph findParagraphFilled(XWPFDocument original, XWPFParagraph op, XWPFDocument filled, String anchor) {
        XWPFParagraph p = findParagraph(filled, anchor);
        if (p != null) {
            return p;
        }
        if (op == null) {
            return null;
        }
        int oi = original.getParagraphs().indexOf(op);
        List<XWPFParagraph> fall = filled.getParagraphs();
        return (oi >= 0 && oi < fall.size()) ? fall.get(oi) : null;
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

    private static String lastParagraphText(XWPFTableCell cell) {
        List<XWPFParagraph> ps = cell.getParagraphs();
        return ps.isEmpty() ? "" : ps.get(ps.size() - 1).getText();
    }

    // Vrednost ISPOD naslova (AFTER_HEADING pri pisanju) - prvi paragraf odmah posle naslova, ili null ako ga nema
    private static String nextParagraphText(XWPFDocument doc, XWPFParagraph heading) {
        List<IBodyElement> body = doc.getBodyElements();
        int at = body.indexOf(heading);
        if (at >= 0 && at + 1 < body.size() && body.get(at + 1) instanceof XWPFParagraph next) {
            return next.getText();
        }
        return null;
    }

    // filledText = originalText + " "? + vrednost (CELL_APPEND/APPEND upisuju dodavanjem) - vraca null ako
    // filledText ne pocinje originalText-om (nista dopisano/neocekivana izmena) ili je dodatak prazan
    private static String diffPrefix(String originalText, String filledText) {
        if (!filledText.startsWith(originalText)) {
            return null;
        }
        String rest = filledText.substring(originalText.length()).trim();
        return rest.isEmpty() ? null : rest;
    }

    // Nalazi VREDNOST upisanu na mestu gde je REGEX (obicno "_{3,}") pogodio u originalu. Radi i kad ISTI pasus
    // ima VISE praznina jednu odmah do druge (npr. "дана ___ 20__ године" - dan-i-mesec pa odmah godina, bez
    // razdvajaca) - takav slucaj bi puko da se trazi da se CEO ostatak originala posle praznine poklopi kao
    // sufiks (ostatak sadrzi JOS jednu, tudju prazninu koja se izmedju vremena i popuni). Zato se ceo pasus deli
    // na SVE staticke segmente (delovi bez donjih crta, izmedju svih praznina) i poravnjava sa FILLED tekstom
    // OD KRAJA UNAZAD (svaki sledeci segment se trazi sto KASNIJE moguce) - to tacno razdvaja polja cak i kad
    // vrednost jednog polja slucajno sadrzi isti tekst kao staticki razdvajac (npr. dan "20" pred statickim "20"
    // ispred dvocifrene godine): trazeci UNAZAD, prvo se pouzdano "zakuje" KRAJ pasusa, pa se svaka sledeca
    // (ranija) praznina razresava u preostalom, sve manjem prostoru.
    private static String diffRegex(String originalText, String filledText, String regex) {
        if (originalText.equals(filledText)) {
            return null;
        }
        Matcher m = Pattern.compile(regex).matcher(originalText);
        if (!m.find()) {
            return null;
        }
        // NAPOMENA: ovde se NAMERNO ne proverava da li filledText pocinje originalText-ovim prefiksom do ovog
        // poklapanja - to bi vazilo samo za PRVU prazninu u pasusu; za drugu i dalju, taj "prefiks" obuhvata i
        // PRVU (vec popunjenu, vise ne doslovnu) prazninu. splitAndAlign ispod ionako ispravno poravnjava SVE
        // praznine odjednom, pa je ova provera suvisna - i, za praznine posle prve, POGRESNA.
        List<int[]> blanks = new ArrayList<>();
        Matcher blankMatcher = Pattern.compile("_+").matcher(originalText);
        while (blankMatcher.find()) {
            blanks.add(new int[]{blankMatcher.start(), blankMatcher.end()});
        }
        int idx = -1;
        for (int i = 0; i < blanks.size(); i++) {
            if (blanks.get(i)[0] == m.start()) {
                idx = i;
                break;
            }
        }
        if (idx < 0) {
            return null;
        }
        List<String> values = splitAndAlign(originalText, filledText, blanks);
        return idx < values.size() ? values.get(idx) : null;
    }

    // Deli originalText na staticke segmente po SVIM datim prazninama (donje crte), pa svaki segment trazi u
    // filledText krecuci OD KRAJA UNAZAD (poslednji segment najkasnije moguce, pa svaki prethodni sve ranije u
    // preostalom prostoru) - vraca vrednost za SVAKU prazninu, istim redosledom kao "blanks" (null gde se ne
    // moze pouzdano odrediti). Vidi diffRegex za objasnjenje zasto se ide unazad.
    private static List<String> splitAndAlign(String originalText, String filledText, List<int[]> blanks) {
        List<String> segments = new ArrayList<>();
        int prevEnd = 0;
        for (int[] b : blanks) {
            segments.add(originalText.substring(prevEnd, b[0]));
            prevEnd = b[1];
        }
        segments.add(originalText.substring(prevEnd));

        int[] starts = new int[segments.size()];
        int cursor = filledText.length();
        for (int i = segments.size() - 1; i >= 0; i--) {
            String seg = segments.get(i);
            int foundAt;
            if (seg.isEmpty()) {
                foundAt = cursor;
            } else {
                foundAt = filledText.lastIndexOf(seg, Math.min(cursor, filledText.length()) - seg.length());
                // lastIndexOf trazi UNAZAD od date pozicije, ali dozvoljava da se poklapanje PROTEGNE PREKO
                // cursor-a (vec dodeljenog prostora sledeceg segmenta) - takvi pokusaji se odbacuju
                while (foundAt >= 0 && foundAt + seg.length() > cursor) {
                    foundAt = foundAt == 0 ? -1 : filledText.lastIndexOf(seg, foundAt - 1);
                }
            }
            if (foundAt < 0) {
                return List.of();
            }
            starts[i] = foundAt;
            cursor = foundAt;
        }

        List<String> values = new ArrayList<>();
        for (int i = 0; i < blanks.size(); i++) {
            int valueStart = starts[i] + segments.get(i).length();
            int valueEnd = starts[i + 1];
            String v = valueEnd > valueStart ? filledText.substring(valueStart, valueEnd).trim() : "";
            values.add(v.isEmpty() || v.matches("_+") ? null : v);
        }
        return values;
    }
}
