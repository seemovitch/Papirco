package agent;

//Spaja (JOIN) tabele iz vise ucitanih dokumenata po identitetu osobe (puno ime): kad se ista osoba pojavljuje u
//dve ili vise tabela, njeni redovi se stapaju u JEDAN, sa kolonama iz svih tih tabela - "izdvoj sve o Luki
//Lukicu" tada nalazi njegove podatke iz OBE tabele odjednom, i za pretragu (EXTRACT_INFORMATION) i za popunjavanje
//obrasca (FILL_FORM), bez ikakve druge izmene u tim delovima koda (obe operacije vec nezavisno obradjuju svaku
//tabelu dokumenta preko AIModel/AIInfoExtractor). Dve tabele se spajaju SAMO ako dele dovoljno istih punih imena
//da to nije slucajnost (MIN_SHARED_NAMES) - inace ostaju odvojene. Red bez para u drugoj tabeli (nepoznato ime,
//ili ime kog nema nigde drugde u grupi) ostaje u spojenoj tabeli kao SOPSTVEN red, sa praznim vrednostima za
//kolone koje poticu iz tabela u kojima ga nema (FULL OUTER JOIN) - nijedan podatak se ne gubi.
//made by: @seemovitch

import model.TableData;
import utils.grammarUtils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public final class TableJoiner {

    // Bar ovoliko zajednickih (punih) imena izmedju dve tabele da bi se uopste razmatrale za spajanje - jedno
    // slucajno poklapanje (cesto prezime) ne sme samo da spoji dve inace nepovezane tabele
    private static final int MIN_SHARED_NAMES = 2;
    // ...ali ni to nije dovoljno kad su obe tabele velike: dve NEPOVEZANE baze od po ~300-400 ljudi iz istog,
    // ogranicenog imenika cestih imena/prezimena slucajno dele DESETINE istih punih imena (proveren slucaj:
    // do ~14% manje tabele). Zato se dodatno trazi da deljena imena pokrivaju znacajan DEO manje tabele - to
    // razlikuje "dve baze koje slucajno dele nekoliko cestih imena" od "dve tabele o (uglavnom) istim ljudima"
    private static final double MIN_SHARED_RATIO = 0.3;

    private TableJoiner() {
    }

    // Vraca NOVU listu tabela: grupe tabela koje dele dovoljno istih punih imena su zamenjene JEDNOM spojenom
    // tabelom (na pocetku liste - da bi je "prvo poklapanje pobedjuje" logika u AIModel/AIInfoExtractor uvek
    // nasla pre nespojenih tabela istih osoba); tabele bez ijednog partnera ostaju kakve jesu, nepromenjene.
    public static List<TableData> withJoins(List<TableData> tables, AIModel model) {
        if (tables.size() < 2) {
            return tables;
        }
        int n = tables.size();
        List<List<String>> namesByTable = new ArrayList<>();
        for (TableData t : tables) {
            List<String> names = new ArrayList<>();
            for (List<String> row : t.getRows()) {
                names.add(nameKey(model, t.getHeaders(), row));
            }
            namesByTable.add(names);
        }

        int[] parent = new int[n];
        for (int i = 0; i < n; i++) {
            parent[i] = i;
        }
        for (int i = 0; i < n; i++) {
            Set<String> namesI = distinctNonNull(namesByTable.get(i));
            if (namesI.isEmpty()) {
                continue;
            }
            for (int j = i + 1; j < n; j++) {
                Set<String> namesJ = distinctNonNull(namesByTable.get(j));
                if (namesJ.isEmpty()) {
                    continue;
                }
                Set<String> shared = new HashSet<>(namesI);
                shared.retainAll(namesJ);
                double ratio = shared.size() / (double) Math.min(namesI.size(), namesJ.size());
                if (shared.size() >= MIN_SHARED_NAMES && ratio >= MIN_SHARED_RATIO) {
                    union(parent, i, j);
                }
            }
        }

        Map<Integer, List<Integer>> groups = new LinkedHashMap<>();
        for (int i = 0; i < n; i++) {
            groups.computeIfAbsent(find(parent, i), k -> new ArrayList<>()).add(i);
        }

        List<TableData> joined = new ArrayList<>();
        List<TableData> standalone = new ArrayList<>();
        for (List<Integer> group : groups.values()) {
            if (group.size() < 2) {
                standalone.add(tables.get(group.get(0)));
            } else {
                joined.add(join(tables, namesByTable, group));
            }
        }
        List<TableData> result = new ArrayList<>(joined);
        result.addAll(standalone);
        return result;
    }

    private static Set<String> distinctNonNull(List<String> names) {
        Set<String> set = new HashSet<>();
        for (String s : names) {
            if (s != null) {
                set.add(s);
            }
        }
        return set;
    }

    // Puno ime tog reda, normalizovano (cirilica->latinica, bez dijakritika, malim slovima) da bi "Luka Lukić" i
    // "luka lukic" i "ЛУКА ЛУКИЋ" bili ISTI kljuc bez obzira na pismo/velika slova; null ako red nema prepoznatljivo ime
    private static String nameKey(AIModel model, List<String> headers, List<String> row) {
        Map<String, String> rowMap = new LinkedHashMap<>();
        for (int c = 0; c < headers.size() && c < row.size(); c++) {
            rowMap.put(headers.get(c), row.get(c));
        }
        String full = model.fullNameOf(rowMap);
        if (full == null || full.isBlank()) {
            return null;
        }
        return grammarUtils.normalizeForMatch(grammarUtils.cyrToLat(full)).toLowerCase(Locale.ROOT).trim();
    }

    private static TableData join(List<TableData> allTables, List<List<String>> allNames, List<Integer> group) {
        List<String> headers = new ArrayList<>();
        int[] colStart = new int[group.size()];
        int[] colCount = new int[group.size()];
        for (int gi = 0; gi < group.size(); gi++) {
            TableData t = allTables.get(group.get(gi));
            colStart[gi] = headers.size();
            colCount[gi] = t.getHeaders().size();
            headers.addAll(t.getHeaders());
        }

        // kljuc (ime, ili sinteticki za red bez prepoznatljivog imena) -> za svaku tabelu grupe, indeks NJENOG
        // reda sa tim kljucem (-1 ako ga ta tabela nema) - LinkedHashMap cuva redosled prvog pojavljivanja
        LinkedHashMap<String, int[]> byKey = new LinkedHashMap<>();
        for (int gi = 0; gi < group.size(); gi++) {
            int ti = group.get(gi);
            TableData t = allTables.get(ti);
            List<String> names = allNames.get(ti);
            for (int ri = 0; ri < t.getRows().size(); ri++) {
                String key = names.get(ri);
                if (key == null) {
                    // bez prepoznatljivog imena - ne spaja se ni sa cim, ostaje sopstven red
                    key = "\u0000row" + ti + "_" + ri;
                }
                int[] rowIdx = byKey.computeIfAbsent(key, k -> {
                    int[] arr = new int[group.size()];
                    Arrays.fill(arr, -1);
                    return arr;
                });
                if (rowIdx[gi] < 0) {
                    rowIdx[gi] = ri;
                }
            }
        }

        List<List<String>> rows = new ArrayList<>();
        for (int[] rowIdx : byKey.values()) {
            List<String> merged = new ArrayList<>(Collections.nCopies(headers.size(), ""));
            for (int gi = 0; gi < group.size(); gi++) {
                if (rowIdx[gi] < 0) {
                    continue;
                }
                List<String> src = allTables.get(group.get(gi)).getRows().get(rowIdx[gi]);
                for (int c = 0; c < colCount[gi] && c < src.size(); c++) {
                    merged.set(colStart[gi] + c, src.get(c));
                }
            }
            rows.add(merged);
        }
        return new TableData(headers, rows);
    }

    private static int find(int[] parent, int x) {
        while (parent[x] != x) {
            parent[x] = parent[parent[x]];
            x = parent[x];
        }
        return x;
    }

    private static void union(int[] parent, int a, int b) {
        int ra = find(parent, a);
        int rb = find(parent, b);
        if (ra != rb) {
            parent[ra] = rb;
        }
    }
}
