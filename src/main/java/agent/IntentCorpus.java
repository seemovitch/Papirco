package agent;

//Ugradjeni korpus za trening klasifikatora namere: veliki broj razlicitih nacina na koje korisnik trazi popunjavanje
//obrasca (FILL_FORM), postavlja pitanje o podacima (EXTRACT_INFORMATION), trazi spajanje vise popunjenih dokumenata
//u Excel (MERGE_DOCUMENTS), ili postavlja agregatno pitanje - prosek/zbir/najveca/najmanja (AGGREGATE_QUERY).
//Generise se deterministicki iz kombinacija glagola, naziva obrasca i "repova" recenice, pa je uvek isti. Kad god se
//korpus promeni, poveca se VERSION i svaki sacuvan model se pri sledecem pokretanju ponovo istrenira (vidi
//AppWindow.loadOrBootstrapModel).
//made by: @seemovitch

import agent.AIModel.TrainingExample;
import agent.IntentClassifier.Intent;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

public final class IntentCorpus {

    public static final int VERSION = 4;

    private IntentCorpus() {
    }

    // Glagoli i fraze koje znace "napravi/popuni obrazac"
    private static final String[] FILL_LEAD = {
            "popuni", "ispuni", "napravi", "napravi mi", "kreiraj", "izradi", "generiši", "pripremi", "izdaj",
            "odštampaj", "štampaj", "sastavi", "uradi", "izbaci", "daj mi", "treba mi", "želim", "hoću", "trebam",
            "molim te popuni", "molim te napravi", "možeš li da napraviš", "možeš li da popuniš", "da li možeš da popuniš",
            "hajde napravi", "ajde popuni", "bi li mogao da napraviš", "popunite", "napravite", "pripremite",
            "hitno napravi", "odmah popuni", "pravi", "izvadi mi", "napiši", "spremi", "popuni mi", "ispuni mi",
            "hoću da napraviš", "želim da popuniš", "potrebno je da napraviš", "treba da popuniš"
    };

    private static final String[] FORM_OBJECTS = {
            "nalog za uplatu", "uplatnicu", "uplatni nalog", "nalog", "obrazac", "formular", "šablon", "uplatnice",
            "nalog za plaćanje", ""
    };

    // Ko/sta se popunjava - razliciti oblici imena, uslova i ukucanih vrednosti
    private static final String[] FILL_TAILS = {
            "za Luku Jovanovića", "za Milana Nikolića i Petra Stefanovića", "na ime Ane Marković", "za sve iz Beograda",
            "za sve uplate veće od 10000", "za korisnika sa ID = 5", "za najveću uplatu", "za uplatioca Vuka Stefanovića",
            "sa iznosom 5000", "za sve", "za Aleksandra Simića, iznos 3000", "", "za luku jovanovica",
            "za ID 7", "za uplate iz Novog Sada", "za sve koji su platili članarinu", "za Uroša Nikolića",
            "za Marka Petrovića, Nikolu Jovanovića i Stefana Iliće", "sa svrhom školarina i iznosom 12.500,00",
            "za Dušana Ilića", "za sve uplate manje od 3000", "za Andreja Stankovića", "za uplatu sa pozivom na broj 731262-13",
            "za sve od Univerziteta u Beogradu", "za Vuka"
    };

    // Recenice bez glagola i bez naziva obrasca - samo osoba/uslov/vrednosti (uz ucitan sablon znace "popuni ga")
    private static final String[] FILL_BARE = {
            "Luka Jovanović", "za Luku Jovanovića", "Milan Nikolić i Petar Stefanović", "svi iz Beograda", "za sve",
            "iznos 5000, svrha članarina", "iznos 3000 dinara", "uplatilac Zoran Zorić, iznos 2500, svrha školarina",
            "za korisnika sa ID = 12", "ID 4", "Ana Marković", "za Uroša Nikolića", "primalac Škola programiranja, iznos 7500",
            "svrha uplate donacija, račun primaoca 170-5980945846-97", "najveća uplata", "za najmanju uplatu"
    };

    // Dodavanje/izmena podataka u tabeli - u ovom projektu je to "davanje podataka" (FILL_FORM)
    private static final String[] EDIT_STATEMENTS = {
            "Dodaj Petra Petrovića iz Niša sa platom 220000", "Marko Markovic je iz Beograda", "Unesi Anu Anić iz Beograda",
            "Marko Markovic ima platu 55000", "Upiši Luku Jovanovića iz Subotice sa iznosom 3000",
            "Dodaj novog radnika Nikola Nikolić iz Kragujevca", "Ilija Simović radi u firmi Telekom",
            "Dodaj Milicu Ilić iz Beograda sa iznosom 3000", "Dopuni tabelu: Ana Anić, Grad = Niš", "Ana Marković je zaposlena",
            "Petar Petrović živi u Nišu", "Ubaci Marka Marković iz Novog Sada, Firma = Microsoft"
    };

    private static final String[] QUESTION_LEAD = {
            "Koliko", "Koja je", "Koji je", "Ko je", "Ko su", "Da li", "Kada je", "Gde je", "Prikaži", "Pokaži", "Nađi",
            "Pronađi", "Izlistaj", "Izvuci", "Reci mi", "Navedi", "Nabroji", "Koliki je", "Koje su", "Kolika je",
            "Šta je", "Zanima me", "Želim da znam", "Da li mi možeš reći", "Koliko ukupno"
    };

    private static final String[] QUESTION_TOPICS = {
            "iznos uplate Luke Jovanovića", "najveća uplata", "prosečna uplata", "zbir svih iznosa", "uplate iz Novog Sada",
            "uplatio Donaciju", "uplata ima Milan Nikolić", "sve uplate veće od 10000", "račun primaoca za Petra Stefanovića",
            "plata Ilije Simovića", "škole u opštini Stari grad", "nije zaposlen", "živi u Beogradu", "najmanja uplata",
            "svrha uplate za Anu Marković", "poziv na broj za Luku Jovanovića", "firma u kojoj radi Nikola Jovanović",
            "ukupna plata", "opština škole Vožd Karađorđe", "uplatio najviše novca", "uplata iz Beograda a ne iz Niša",
            "mesto uplate za Uroša Nikolića", "primalac uplate sa ID = 4", "sve o Novaku Đokoviću", "zaposlenih ima u tabeli",
            "banka primaoca za Dušana Ilića", "datum uplate Marka Petrovića", "uplata ima ukupno", "uplaćeno za članarinu"
    };

    private static final String[] QUESTION_STATEMENTS = {
            "Ko je iz Beograda a nije zaposlen?", "Koja je najveća uplata?", "Koliki je zbir svih plata?",
            "Kolika je plata Nikole Jovanovića?", "Ko nije zaposlen?", "Koje uplate su iz Novog Sada?",
            "Sve informacije o Marku Petroviću", "Podaci o Milanu Nikoliću", "Prikaži sve uplate veće od 5000",
            "Šta piše za Luku Jovanovića", "Uplate Ane Marković", "Plata Ilije Simovića", "iznos uplate za ID = 3",
            "Ko je uplatio Članarinu?", "Da li Luka Jovanović ima uplatu veću od 3000?"
    };

    // ---- MERGE_DOCUMENTS: "Spoji ove dokumente u Excel" - ista reci kao PromptRouter.MERGE_STEMS/CONVERT_STEMS/
    // EXCEL_WORDS/DOC_STEMS, da klasifikator uci isti obrazac koji taj regeks vec prepoznaje (regeks ostaje
    // nadlezan za stvarnu odluku u submitPrompt - ovo je samo drugi, probabilisticki signal za istu nameru)
    private static final String[] MERGE_LEAD = {
            "spoji", "spoji mi", "molim te spoji", "možeš li da spojiš", "objedini", "ujedini", "sjedini", "združi",
            "kombinuj", "sastavi", "pretvori", "prebaci", "izvezi", "izvezi mi", "sačuvaj", "ubaci", "napravi excel od",
            "napravi jedan excel od", "hajde spoji", "ajde objedini"
    };
    private static final String[] MERGE_TAILS = {
            "ove dokumente u excel", "ove dokumente u eksel", "sve ove obrasce u jedan excel",
            "popunjene obrasce u eksel", "ova dva fajla u xlsx", "sve prikačene dokumente u excel tabelu",
            "ove word fajlove u excel", "ove prijave u jedan excel", "sve obrasce u jedan xlsx fajl",
            "ove formulare u excel", "ove uplatnice u jednu excel tabelu", "sve prikačene fajlove u excel",
            "ove popunjene prijave u eksel tabelu", "ova tri dokumenta u jedan excel fajl"
    };

    // ---- AGGREGATE_QUERY: "Prosek plata iz Beograda" - ista reci kao AIModel.MAX_PATTERN/MIN_PATTERN/
    // AVERAGE_PATTERN/SUM_PATTERN, iz istog razloga kao kod MERGE_DOCUMENTS gore
    private static final String[] AGGREGATE_LEAD = {
            "koja je", "koji je", "koliki je", "kolika je", "koje su", "izračunaj", "koliko iznosi", "prikaži",
            "pokaži", "daj mi", "reci mi", "zanima me", "koliko je"
    };
    private static final String[] AGGREGATE_TOPICS = {
            "prosečna plata", "prosek plata iz Beograda", "najveća uplata", "najmanja uplata", "zbir svih iznosa",
            "suma svih plata", "maksimalna plata", "minimalna uplata", "ukupan zbir uplata iz Novog Sada",
            "prosečan iznos uplate", "najveći iznos u tabeli", "zbir plata zaposlenih", "prosek uplata za članarinu",
            "maksimum uplate Luke Jovanovića", "minimum plata u firmi", "prosečna plata zaposlenih u Nišu",
            "najveća plata u tabeli", "zbir svih plata", "sabirak svih uplata", "ukupna suma plata"
    };

    // ---- Analiticka pitanja (Zorka 1.9): brojanje, procenti, grupe, sortiranje, pobede, rang liste, razlike ----------
    // Uce ih samo modeli sa obelezjem AIModel.ANALYTICS (vidi examplesFor), pa stariji modeli ostaju isti. Namerno nisu
    // ista pitanja kao u test skupovima (training/heldout-analytics.tsv, heldout2-analytics.tsv) - inace bi test merio
    // pamcenje, a ne razumevanje.
    private static final String[] ANALYTICS_LEAD = {"", "reci mi"};
    private static final String[] ANALYTICS_TOPICS = {
            "na koliko mesta je lista_2 imala više od 50 glasova", "u koliko okruga je izlaznost veća od 70%",
            "koliko biračkih mesta ima više od 1000 birača", "koliki je procenat glasova liste lista_5",
            "koliki udeo ima lista_4 u ukupnim glasovima", "kakva je izlaznost po regionima",
            "izlaznost u procentima za svaku opštinu", "koji region ima najmanju izlaznost", "u kom okrugu je najveći odziv",
            "koje mesto ima najviše upisanih birača", "sortiraj opštine po broju birača",
            "poređaj okruge od najveće izlaznosti", "rangiraj sve liste po glasovima", "napravi rang listu lista",
            "ko je pobedio u opštini Vračar", "koja stranka je pobedila u regionu", "na koliko biračkih mesta je pobedila lista_4",
            "u koliko okruga je lista_2 bila prva", "kolika je razlika u glasovima između lista_2 i lista_4",
            "uporedi izlaznost Novog Sada sa celom tabelom", "koliko ima mesta gde niko nije glasao",
            "koja biračka mesta imaju manje od 10% nevažećih", "prikaži procenat nevažećih listića po okruzima",
            "koliko je birača izašlo na izbore", "koliki je odziv u Zemunu", "koje je najmanje biračko mesto",
            "gde je bilo najviše nevažećih glasova", "koliko opština ima izlaznost manju od 50%",
            "zbir glasova liste lista_2 po opštinama", "broj birača po okrugu", "koja lista je druga po glasovima",
            "koji kandidat je dobio najviše glasova u Nišu"
    };

    static List<TrainingExample> analyticsExamples() {
        List<TrainingExample> list = new ArrayList<>();
        int k = 0;
        for (String lead : ANALYTICS_LEAD) {
            for (String topic : ANALYTICS_TOPICS) {
                String text = (lead + " " + topic).trim();
                list.add(aggregate(Character.toUpperCase(text.charAt(0)) + text.substring(1) + "?"));
                if (k++ % 2 == 0) {
                    list.add(aggregate(text.toLowerCase()));
                }
            }
        }
        return list;
    }

    // Korpus za dati model: ugradjeni primeri, a za modele sa analitikom (Zorka 1.9+) i analiticka pitanja
    public static List<TrainingExample> examplesFor(AIModel model) {
        List<TrainingExample> list = examples();
        if (model != null && (model.getFeatureSet() & AIModel.ANALYTICS) != 0) {
            list.addAll(analyticsExamples());
        }
        return list;
    }

    public static List<TrainingExample> examples() {
        List<TrainingExample> list = new ArrayList<>();

        int k = 0;
        for (String lead : FILL_LEAD) {
            for (String object : FORM_OBJECTS) {
                for (String tail : FILL_TAILS) {
                    // svaka osma kombinacija (deterministicki) - dovoljno raznovrsno, a klase ostaju uravnotezene
                    // (nebalansiran korpus bi klasifikator naginjao ka jednoj nameri kad nema jasnih reci)
                    if (k++ % 8 == 0) {
                        list.add(fill((lead + " " + object + " " + tail).trim().replaceAll("\\s+", " ")));
                    }
                }
            }
        }
        for (String bare : FILL_BARE) {
            list.add(fill(bare));
            list.add(fill(bare.toUpperCase()));
            list.add(fill(bare.toLowerCase()));
        }
        for (String s : EDIT_STATEMENTS) {
            list.add(fill(s));
            list.add(fill(s.toLowerCase()));
        }

        k = 0;
        for (String lead : QUESTION_LEAD) {
            for (String topic : QUESTION_TOPICS) {
                list.add(extract(lead + " " + topic + "?"));
                // ista pitanja i bez upitnika, malim slovima
                if (k++ % 2 == 0) {
                    list.add(extract((lead + " " + topic).toLowerCase()));
                }
            }
        }
        for (String q : QUESTION_STATEMENTS) {
            list.add(extract(q));
            list.add(extract(q.toLowerCase()));
            list.add(extract(q.replace("?", "")));
        }
        k = 0;
        for (String lead : MERGE_LEAD) {
            for (String tail : MERGE_TAILS) {
                if (k++ % 2 == 0) {
                    list.add(merge((lead + " " + tail).trim()));
                }
            }
        }

        k = 0;
        for (String lead : AGGREGATE_LEAD) {
            for (String topic : AGGREGATE_TOPICS) {
                list.add(aggregate(lead + " " + topic + "?"));
                if (k++ % 2 == 0) {
                    list.add(aggregate((lead + " " + topic).toLowerCase()));
                }
            }
        }

        list.addAll(fromResource());
        return list;
    }

    // Primeri generisani iz baza podataka i obrazaca (resources/training/intent-data.tsv, linija = KLASA<TAB>tekst): pitanja o
    // kolonama, redovima, grupama i agregatima (EXTRACT_INFORMATION) i zahtevi za popunjavanje obrazaca sa razlicitim nazivima
    // obrasca, osobama, grupama i ukucanim vrednostima (FILL_FORM)
    private static List<TrainingExample> fromResource() {
        List<TrainingExample> list = new ArrayList<>();
        try (InputStream in = IntentCorpus.class.getResourceAsStream("/training/intent-data.tsv")) {
            if (in == null) {
                return list;
            }
            BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
            String line;
            while ((line = reader.readLine()) != null) {
                int tab = line.indexOf('\t');
                if (tab <= 0) {
                    continue;
                }
                String text = line.substring(tab + 1).trim();
                if (text.isEmpty()) {
                    continue;
                }
                list.add(line.startsWith("FILL") ? fill(text) : extract(text));
            }
        } catch (IOException e) {
            // bez resursa ostaje ugradjeni korpus
        }
        return list;
    }

    private static TrainingExample fill(String text) {
        return new TrainingExample(text, Intent.FILL_FORM);
    }

    private static TrainingExample extract(String text) {
        return new TrainingExample(text, Intent.EXTRACT_INFORMATION);
    }

    private static TrainingExample merge(String text) {
        return new TrainingExample(text, Intent.MERGE_DOCUMENTS);
    }

    private static TrainingExample aggregate(String text) {
        return new TrainingExample(text, Intent.AGGREGATE_QUERY);
    }
}
