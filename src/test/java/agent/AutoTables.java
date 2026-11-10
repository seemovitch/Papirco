package agent;

import model.DocumentData;
import model.TableData;
import java.util.*;

// Zorka 2.0: sest obicnih tabela bez paketa konteksta (izmisljeni podaci, deterministicki - isti Random seme daje
// iste tabele na svakom racunaru): Z zaposleni, F fakture, S studenti, M magacin (skraceni nazivi kolona),
// N nekretnine i A automobili (vrste tabela za koje opsti recnik nije pisan dok su pravljena pitanja)
final class AutoTables {
    static final String[] IMENA = {"Marko", "Jelena", "Nikola", "Ana", "Stefan", "Milica", "Luka", "Jovana", "Petar", "Teodora",
            "Uroš", "Katarina", "Đorđe", "Ivana", "Filip", "Marija", "Vuk", "Sara", "Aleksa", "Nevena", "Miloš", "Tamara",
            "Dušan", "Snežana", "Bojan", "Dragana", "Igor", "Vesna", "Nemanja", "Kristina", "Lazar", "Mina"};
    static final String[] PREZIMENA = {"Petrović", "Jovanović", "Nikolić", "Marković", "Đorđević", "Stojanović", "Ilić",
            "Stanković", "Pavlović", "Milošević", "Popović", "Kostić", "Savić", "Lukić", "Tomić", "Ristić", "Mitić", "Babić",
            "Simić", "Kovačević", "Lazić", "Vasić", "Krstić", "Obradović", "Todorović", "Zorić", "Mladenović", "Bošković",
            "Radović", "Gajić", "Antić", "Filipović"};

    static DocumentData doc(String id) {
        if (id.length() == 2 && id.endsWith("E")) {
            return new DocumentData(new ArrayList<>(List.of(english(table(id.substring(0, 1))))), "");
        }
        return new DocumentData(new ArrayList<>(List.of(table(id))), "");
    }

    // Iste tabele na engleskom (nazivi kolona i vrednosti) - za engleski jezik aplikacije: "ZE", "FE", ...
    static final Map<String, String> EN = new HashMap<>();
    static {
        String[] pairs = {
                "Ime", "Name", "Prezime", "Surname", "Sektor", "Department", "Grad", "City", "Datum zaposlenja", "Hire date",
                "Godine", "Age", "Plata", "Salary", "Prodaja", "Sales", "Finansije", "Finance", "Logistika", "Logistics",
                "Beograd", "Belgrade", "Broj fakture", "Invoice number", "Kupac", "Customer", "Proizvod", "Product",
                "Kategorija", "Category", "Količina", "Quantity", "Cena po komadu", "Unit price", "Ukupno", "Total", "Datum", "Date",
                "Miš", "Mouse", "Tastatura", "Keyboard", "Stolica", "Chair", "Sto", "Desk", "Papir A4", "Paper A4",
                "Elektronika", "Electronics", "Oprema", "Accessories", "Nameštaj", "Furniture", "Potrošni materijal", "Supplies",
                "Plaćeno", "Paid", "Neplaćeno", "Unpaid", "Broj indeksa", "Student ID", "Ime i prezime", "Full name", "Smer", "Major",
                "Godina studija", "Year of study", "Prosečna ocena", "Average grade", "ESPB", "ECTS", "Mesto rođenja", "Place of birth",
                "Informatika", "Computer Science", "Menadžment", "Management", "Turizam", "Tourism", "Ekonomija", "Economics",
                "Adresa", "Address", "Tip", "Type", "Kvadratura", "Area", "Broj soba", "Rooms", "Sprat", "Floor", "Cena (EUR)", "Price (EUR)",
                "Godina izgradnje", "Year built", "Stan", "Apartment", "Kuća", "House", "Garsonjera", "Studio",
                "Marka", "Make", "Godište", "Year", "Kilometraža", "Mileage", "Gorivo", "Fuel", "Snaga (KS)", "Power (HP)", "Cena", "Price",
                "Dizel", "Diesel", "Benzin", "Petrol", "Benzin + gas", "Petrol + LPG",
                "Šifra", "Code", "Naziv art.", "Item name", "Kat.", "Cat.", "Kol.", "Qty", "Jed. cena", "Unit price", "Dobavljač", "Supplier",
                "Min. zaliha", "Min. stock", "Vijak M6", "Screw M6", "Vijak M8", "Screw M8", "Šarka", "Hinge", "Ručka", "Handle",
                "Lepak za drvo", "Wood glue", "Silikon", "Silicone", "Boja bela", "White paint", "Lak", "Varnish", "Brusni papir", "Sandpaper",
                "Čekić", "Hammer", "Odvijač", "Screwdriver", "Klešta", "Pliers", "Metar", "Tape measure", "Bušilica", "Drill",
                "Brusilica", "Grinder", "Ubodna testera", "Jigsaw", "Kabl 3x1.5", "Cable 3x1.5", "Utičnica", "Socket", "Prekidač", "Switch",
                "Sijalica LED", "LED bulb", "Rukavice", "Gloves", "Naočare", "Goggles", "Maska", "Mask", "Kaciga", "Helmet",
                "Merdevine", "Ladder", "Okov", "Hardware", "Hemija", "Chemicals", "Alat", "Tools", "Mašine", "Machines",
                "Elektro", "Electrical", "Zaštita", "Safety", "Gvožđara Plus", "Hardware Plus"};
        for (int i = 0; i < pairs.length; i += 2) {
            EN.put(pairs[i], pairs[i + 1]);
        }
    }

    static TableData english(TableData t) {
        List<String> h = t.getHeaders().stream().map(c -> EN.getOrDefault(c, c)).toList();
        List<List<String>> rows = new ArrayList<>();
        for (List<String> row : t.getRows()) {
            rows.add(row.stream().map(c -> EN.getOrDefault(c, c)).toList());
        }
        return new TableData(h, rows);
    }

    static TableData table(String id) {
        Random r = new Random(id.hashCode() * 31L + 7);
        List<String> h;
        List<List<String>> rows = new ArrayList<>();
        switch (id) {
            case "Z" -> {
                h = List.of("Ime", "Prezime", "Sektor", "Grad", "Datum zaposlenja", "Godine", "Plata", "Bonus");
                String[] sek = {"Prodaja", "Marketing", "IT", "Finansije", "Logistika"};
                String[] grad = {"Beograd", "Novi Sad", "Niš", "Kragujevac"};
                for (int i = 0; i < 30; i++) {
                    String s = sek[r.nextInt(sek.length)];
                    int base = switch (s) { case "IT" -> 150000; case "Finansije" -> 120000; case "Marketing" -> 100000; default -> 85000; };
                    rows.add(List.of(IMENA[i], PREZIMENA[i], s, grad[r.nextInt(grad.length)],
                            String.format("%02d.%02d.%d", 1 + r.nextInt(28), 1 + r.nextInt(12), 2010 + r.nextInt(15)),
                            "" + (23 + r.nextInt(40)), "" + (base + r.nextInt(60) * 1000), "" + (r.nextInt(11) * 5000)));
                }
            }
            case "F" -> {
                h = List.of("Broj fakture", "Kupac", "Proizvod", "Kategorija", "Količina", "Cena po komadu", "Ukupno", "Datum", "Status");
                String[] kupci = {"Alfa d.o.o.", "Beta Trade", "Gama Market", "Delta Plus", "Omega Group", "Sigma Shop"};
                String[][] proizvodi = {{"Laptop", "Elektronika", "95000"}, {"Monitor", "Elektronika", "28000"}, {"Miš", "Oprema", "1500"},
                        {"Tastatura", "Oprema", "3500"}, {"Stolica", "Nameštaj", "18000"}, {"Sto", "Nameštaj", "32000"},
                        {"Papir A4", "Potrošni materijal", "650"}, {"Toner", "Potrošni materijal", "7200"}};
                for (int i = 0; i < 40; i++) {
                    String[] p = proizvodi[r.nextInt(proizvodi.length)];
                    int kol = 1 + r.nextInt(p[2].length() <= 4 ? 50 : 8);
                    int cena = Integer.parseInt(p[2]);
                    rows.add(List.of("F-2024-" + String.format("%03d", i + 1), kupci[r.nextInt(kupci.length)], p[0], p[1], "" + kol,
                            "" + cena, "" + (kol * cena), String.format("%02d.%02d.2024", 1 + r.nextInt(28), 1 + r.nextInt(12)),
                            r.nextInt(4) == 0 ? "Neplaćeno" : "Plaćeno"));
                }
            }
            case "S" -> {
                h = List.of("Broj indeksa", "Ime i prezime", "Smer", "Godina studija", "Prosečna ocena", "ESPB", "Mesto rođenja");
                String[] smer = {"Informatika", "Menadžment", "Turizam", "Ekonomija"};
                String[] mesto = {"Beograd", "Čačak", "Kraljevo", "Subotica", "Valjevo", "Beograd", "Niš"};
                for (int i = 0; i < 30; i++) {
                    int god = 1 + r.nextInt(4);
                    rows.add(List.of(String.format("%d/%04d", 2020 + (4 - god), 10 + i * 7), IMENA[(i + 5) % IMENA.length] + " " + PREZIMENA[(i * 3) % PREZIMENA.length],
                            smer[r.nextInt(smer.length)], "" + god, String.format(Locale.ROOT, "%.2f", 6.5 + r.nextInt(350) / 100.0).replace('.', ','),
                            "" + (god - 1) * 60 + r.nextInt(7) * 6 * 0 + "", mesto[r.nextInt(mesto.length)]));
                }
                // ESPB: (godina-1)*60 + nesto
                for (int i = 0; i < rows.size(); i++) {
                    List<String> row = new ArrayList<>(rows.get(i));
                    row.set(5, "" + (Integer.parseInt(row.get(3)) - 1) * 60 + "");
                    row.set(5, "" + (Integer.parseInt(row.get(5)) + r.nextInt(10) * 6));
                    rows.set(i, row);
                }
            }
            case "N" -> {
                h = List.of("Adresa", "Grad", "Tip", "Kvadratura", "Broj soba", "Sprat", "Cena (EUR)", "Godina izgradnje");
                String[] ulice = {"Bulevar oslobođenja", "Njegoševa", "Cara Dušana", "Vojvode Stepe", "Kneza Miloša", "Zmaj Jovina", "Svetog Save", "Nemanjina"};
                String[] grad = {"Beograd", "Novi Sad", "Niš", "Kragujevac"};
                String[] tip = {"Stan", "Kuća", "Garsonjera"};
                for (int i = 0; i < 28; i++) {
                    String t = tip[r.nextInt(tip.length)];
                    int kv = t.equals("Garsonjera") ? 20 + r.nextInt(15) : t.equals("Kuća") ? 90 + r.nextInt(150) : 40 + r.nextInt(70);
                    String g = grad[r.nextInt(grad.length)];
                    int perM = (g.equals("Beograd") ? 2600 : g.equals("Novi Sad") ? 2100 : 1300) + r.nextInt(8) * 100;
                    rows.add(List.of(ulice[r.nextInt(ulice.length)] + " " + (1 + r.nextInt(120)), g, t, "" + kv,
                            "" + (t.equals("Garsonjera") ? 1 : 1 + kv / 30), "" + (t.equals("Kuća") ? 0 : r.nextInt(9)), "" + (kv * perM),
                            "" + (1960 + r.nextInt(64))));
                }
            }
            case "A" -> {
                h = List.of("Marka", "Model", "Godište", "Kilometraža", "Gorivo", "Snaga (KS)", "Cena");
                String[][] auta = {{"Volkswagen", "Golf"}, {"Volkswagen", "Passat"}, {"Škoda", "Octavia"}, {"Škoda", "Fabia"}, {"Opel", "Astra"},
                        {"Fiat", "Punto"}, {"Toyota", "Corolla"}, {"Renault", "Clio"}, {"Peugeot", "308"}, {"BMW", "320d"}};
                String[] gorivo = {"Dizel", "Benzin", "Benzin + gas"};
                for (int i = 0; i < 26; i++) {
                    String[] a = auta[r.nextInt(auta.length)];
                    int god = 2005 + r.nextInt(18);
                    rows.add(List.of(a[0], a[1], "" + god, "" + ((2024 - god) * 15000 + r.nextInt(20000)), gorivo[r.nextInt(gorivo.length)],
                            "" + (70 + r.nextInt(12) * 10), "" + (2000 + (god - 2005) * 900 + r.nextInt(30) * 100)));
                }
            }
            default -> {
                h = List.of("Šifra", "Naziv art.", "Kat.", "Kol.", "Jed. cena", "Dobavljač", "Min. zaliha");
                String[][] art = {{"Vijak M6", "Okov"}, {"Vijak M8", "Okov"}, {"Šarka", "Okov"}, {"Ručka", "Okov"}, {"Lepak za drvo", "Hemija"},
                        {"Silikon", "Hemija"}, {"Boja bela", "Hemija"}, {"Lak", "Hemija"}, {"Brusni papir", "Alat"}, {"Čekić", "Alat"},
                        {"Odvijač", "Alat"}, {"Klešta", "Alat"}, {"Metar", "Alat"}, {"Bušilica", "Mašine"}, {"Brusilica", "Mašine"},
                        {"Ubodna testera", "Mašine"}, {"Kabl 3x1.5", "Elektro"}, {"Utičnica", "Elektro"}, {"Prekidač", "Elektro"},
                        {"Sijalica LED", "Elektro"}, {"Rukavice", "Zaštita"}, {"Naočare", "Zaštita"}, {"Maska", "Zaštita"},
                        {"Kaciga", "Zaštita"}, {"Merdevine", "Alat"}};
                String[] dob = {"Tehnomarket", "Gvožđara Plus", "Alatnica", "ProMont"};
                for (int i = 0; i < art.length; i++) {
                    rows.add(List.of("A" + (100 + i), art[i][0], art[i][1], "" + r.nextInt(400), "" + (50 + r.nextInt(300) * 50),
                            dob[r.nextInt(dob.length)], "" + (10 + r.nextInt(5) * 10)));
                }
            }
        }
        return new TableData(h, rows);
    }
}
