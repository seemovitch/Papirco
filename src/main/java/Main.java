import model.Document;
import model.DocumentData;
import model.FormTemplate;
import service.DocumentService;
import utils.docUtils;

import agent.AIModel;
import agent.AIModel.TrainingExample;
import agent.AIModel.EntityTrainingExample;
import agent.AIInfoExtractor;
import agent.IntentClassifier.Intent;
import agent.ModelArchive;
import form.Filler;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Scanner;

//Interaktivni CLI: prompt se pamti i trenira se na njemu, 'file <putanja>' ucitava dokument za AI obradu
//made by: @seemovitch
public class Main {

    // Arhiva verzija modela (agent.ModelArchive) - CLI deli ISTU aktivnu (najnoviju) verziju sa GUI-jem (ui.AppWindow), tako
    // da naucen model ostaje isti bez obzira kroz koji je ulaz pokrenut. Ucitava se lokalna kopija (models/local/) ako postoji,
    // inace fabricka; cuva se uvek u lokalnu kopiju
    private static final ModelArchive MODEL_ARCHIVE = new ModelArchive();
    private static final ModelArchive.ModelEntry MODEL_ENTRY = MODEL_ARCHIVE.latest();

    public static void main(String[] args) {
        utils.AppPaths.prepare();
        utils.AppLog.init("Papirco (CLI)");
        AIModel model = loadOrBootstrapModel();
        AIInfoExtractor extractor = new AIInfoExtractor(model);
        DocumentData currentDocument = null;
        FormTemplate currentFormTemplate = null;
        String currentFormPath = null;

        Scanner scanner = new Scanner(System.in);
        System.out.println("Unesi prompt, '/file <putanja>' da ucitas dokument, '/form <putanja>' da ucitas sablon formulara,");
        System.out.println("'/nauci <rec>' da naucis model novu rec/entitet koju je promasio,");
        System.out.println("'/nauci <nadimak/pojam> = <ispravna vrednost>' da naucis alias za mesto/osobu/pojam, ili '/exit' za izlaz.");

        while (true) {
            System.out.print("> ");
            if (!scanner.hasNextLine()) {
                break;
            }
            String input = scanner.nextLine().trim();
            if (input.isEmpty()) {
                continue;
            }
            if (input.equalsIgnoreCase("/exit") || input.equalsIgnoreCase("/quit")) {
                break;
            }

            if (input.toLowerCase(Locale.ROOT).startsWith("/file ")) {
                currentDocument = loadDocument(input.substring(6).trim());
                continue;
            }

            if (input.toLowerCase(Locale.ROOT).startsWith("/form ")) {
                String formPath = input.substring(6).trim();
                FormTemplate template = loadFormTemplate(formPath);
                if (template != null) {
                    currentFormTemplate = template;
                    currentFormPath = formPath;
                    System.out.println("Sablon ucitan, prazna polja: " + template.getFields());
                }
                continue;
            }

            if (input.toLowerCase(Locale.ROOT).startsWith("/nauci ")) {
                teach(model, scanner, input.substring(7).trim());
                continue;
            }

            Intent predicted = model.classify(input);
            List<String> entities = model.extractEntities(input);
            System.out.println("Namera: " + predicted);
            System.out.println("Entiteti: " + entities);

            Intent label = confirmOrCorrect(scanner, predicted);
            model.train(List.of(new TrainingExample(input, label)));
            try {
                model.save(MODEL_ARCHIVE.saveTarget(MODEL_ENTRY).toString());
                System.out.println("Prompt zapamcen, model istreniran i sacuvan.");
            } catch (IOException e) {
                System.out.println("Prompt zapamcen i model istreniran, ali cuvanje na disk nije uspelo: " + e.getMessage());
            }

            if (currentDocument != null) {
                Map<String, String> results = extractor.process(currentDocument, input);
                printResults(results);

                boolean mentionsLoadedForm = currentFormTemplate != null
                        && model.mentionsTerm(input, formBaseName(currentFormPath));

                if (label == Intent.FILL_FORM && mentionsLoadedForm) {
                    try {
                        List<Map<String, String>> resolvedFieldsList = extractor.resolveFormFieldsForAll(currentFormTemplate, currentDocument, input);
                        printResolvedFields(resolvedFieldsList);
                        Path folder = new Filler().fillDocxTemplateForAll(currentFormPath, resolvedFieldsList);
                        if (folder != null) {
                            System.out.println("Gotovo! Popunjen(i) sablon(i) sacuvan(i) u: " + folder);
                        } else {
                            System.out.println("Nijedno polje sablona nije moglo da se popuni.");
                        }
                    } catch (IOException e) {
                        System.out.println(utils.AppLog.userMessage("popunjavanju šablona", e));
                    }
                } else if (label == Intent.FILL_FORM) {
                    try {
                        Path folder = new Filler().fill(results);
                        if (folder != null) {
                            System.out.println("Obrazac popunjen, rezultati sacuvani u: " + folder);
                        } else {
                            System.out.println("Nista nije pronadjeno - obrazac nije napravljen.");
                        }
                    } catch (IOException e) {
                        System.out.println("Rezultati pronadjeni, ali upis obrasca na Desktop nije uspeo: " + e.getMessage());
                    }
                }
            } else {
                System.out.println("(Nijedan dokument nije ucitan - koristi 'file <putanja>' da ucitas jedan.)");
            }
        }

        System.out.println("Cao!");
    }

    // '/nauci <rec>' ucci model da je 'rec' entitet; '/nauci <nadimak> = <vrednost>' dodaje alias/sinonim.
    // Ako <nadimak> vec postoji sa DRUGACIJOM vrednoscu, prvo trazi potvrdu - inace bi se stari alias
    // necujno pregazio bez ikakvog traga (nista ne upozorava korisnika da je prethodno znacenje izgubljeno).
    private static void teach(AIModel model, Scanner scanner, String input) {
        if (input.isEmpty()) {
            System.out.println("Napisi '/nauci <rec>' ili '/nauci <nadimak> = <ispravna vrednost>'.");
            return;
        }

        try {
            if (input.contains("=")) {
                String[] parts = input.split("=", 2);
                String alias = parts[0].trim();
                String value = parts[1].trim();
                if (alias.isEmpty() || value.isEmpty()) {
                    System.out.println("Format: '/nauci <nadimak> = <ispravna vrednost>'.");
                    return;
                }

                String existing = model.getAliases().get(alias);
                if (existing != null && !existing.equalsIgnoreCase(value)) {
                    System.out.print("Upozorenje: \"" + alias + "\" vec znaci \"" + existing + "\". Zameniti sa \""
                            + value + "\"? [d/N]: ");
                    String confirm = scanner.hasNextLine() ? scanner.nextLine().trim() : "";
                    if (!confirm.equalsIgnoreCase("d") && !confirm.equalsIgnoreCase("da")) {
                        System.out.println("Zadrzano staro znacenje: \"" + alias + "\" = \"" + existing + "\".");
                        return;
                    }
                }

                model.addAlias(alias, value);
                model.save(MODEL_ARCHIVE.saveTarget(MODEL_ENTRY).toString());
                System.out.println("Naučeno: \"" + alias + "\" sada znaci isto sto i \"" + value + "\".");
            } else {
                model.teachEntity(input);
                model.save(MODEL_ARCHIVE.saveTarget(MODEL_ENTRY).toString());
                System.out.println("Naučeno: \"" + input + "\" ce ubuduce biti prepoznato kao entitet.");
            }
        } catch (IOException e) {
            System.out.println("Naucio sam, ali cuvanje na disk nije uspelo: " + e.getMessage());
        }
    }

    // Ispisuje rezultate na citljiv nacin - jedan upit po bloku, svaki red posebno umesto sirovog Map ispisa
    private static void printResults(Map<String, String> results) {
        boolean anyFound = false;
        for (Map.Entry<String, String> entry : results.entrySet()) {
            if (entry.getValue() == null || entry.getValue().isBlank()) {
                continue;
            }
            anyFound = true;
            System.out.println("\"" + entry.getKey() + "\":");
            for (String row : entry.getValue().split(";\\s*")) {
                System.out.println("  - " + row.trim());
            }
        }
        if (!anyFound) {
            System.out.println("Nista nije pronadjeno.");
        }
    }

    // Ispisuje popunjena polja formulara po osobi, citljivo, umesto liste sirovih mapa
    private static void printResolvedFields(List<Map<String, String>> resolvedFieldsList) {
        if (resolvedFieldsList.isEmpty()) {
            System.out.println("Nijedna osoba nije pronadjena za popunjavanje.");
            return;
        }
        System.out.println("Pronadjeno osoba: " + resolvedFieldsList.size());
        int i = 1;
        for (Map<String, String> fields : resolvedFieldsList) {
            System.out.println(i++ + ".");
            for (Map.Entry<String, String> entry : fields.entrySet()) {
                System.out.println("   " + entry.getKey() + ": " + entry.getValue());
            }
        }
    }

    // Trazi od korisnika da potvrdi ili ispravi predikciju pre nego sto se ona iskoristi za trening
    private static Intent confirmOrCorrect(Scanner scanner, Intent predicted) {
        System.out.print("Da li je namera tacna? [Enter = da, ili unesi ispravnu: EXTRACT_INFORMATION/FILL_FORM]: ");
        if (!scanner.hasNextLine()) {
            return predicted;
        }

        String answer = scanner.nextLine().trim();
        if (answer.isEmpty() || answer.equalsIgnoreCase("y") || answer.equalsIgnoreCase("da")) {
            return predicted;
        }

        try {
            Intent corrected = Intent.valueOf(answer.toUpperCase(Locale.ROOT));
            if (corrected != predicted) {
                System.out.println("Ispravljeno na: " + corrected);
            }
            return corrected;
        } catch (IllegalArgumentException e) {
            System.out.println("Nepoznata namera '" + answer + "' - zadrzavam predikciju: " + predicted);
            return predicted;
        }
    }

    private static DocumentData loadDocument(String path) {
        try {
            String fileName = Path.of(path).getFileName().toString();
            Document document = new Document(fileName, path, docUtils.determineType(path));
            DocumentData data = new DocumentService().parse(document);
            System.out.println("Dokument ucitan: " + path);
            return data;
        } catch (Exception e) {
            System.out.println(utils.AppLog.userMessage("učitavanju fajla", e));
            return null;
        }
    }

    private static String formBaseName(String formPath) {
        return Path.of(formPath).getFileName().toString().replaceFirst("(?i)\\.docx$", "");
    }

    private static FormTemplate loadFormTemplate(String path) {
        try {
            String fileName = Path.of(path).getFileName().toString();
            Document document = new Document(fileName, path, docUtils.determineType(path));
            DocumentData data = new DocumentService().parse(document);
            return FormTemplate.detectBlanks(fileName, data.getText());
        } catch (Exception e) {
            System.out.println(utils.AppLog.userMessage("učitavanju šablona", e));
            return null;
        }
    }

    private static AIModel loadOrBootstrapModel() {
        AIModel model = null;

        Path modelFile = MODEL_ARCHIVE.fileToLoad(MODEL_ENTRY);
        if (Files.exists(modelFile)) {
            try {
                model = AIModel.load(modelFile.toString());
                System.out.println("Ucitano prethodno sacuvano stanje modela iz: " + modelFile.toAbsolutePath());
            } catch (Exception e) {
                System.out.println(utils.AppLog.warning("sačuvan model nije učitan, pravim novi", e));
            }
        }

        if (model == null) {
            model = new AIModel();
            model.train(List.of(
                    new TrainingExample("Izvuci mi ime i prezime iz dokumenta", Intent.EXTRACT_INFORMATION),
                    new TrainingExample("Koja je cena proizvoda u tabeli", Intent.EXTRACT_INFORMATION),
                    new TrainingExample("Pronadji podatke o zaposlenom", Intent.EXTRACT_INFORMATION),
                    new TrainingExample("Koje su vrednosti u koloni Godine", Intent.EXTRACT_INFORMATION),
                    new TrainingExample("Daj mi sve informacije o narudzbini", Intent.EXTRACT_INFORMATION),
                    new TrainingExample("Popuni formular sa mojim podacima", Intent.FILL_FORM),
                    new TrainingExample("Unesi ime i prezime u polje", Intent.FILL_FORM),
                    new TrainingExample("Kreiraj novi obrazac za prijavu", Intent.FILL_FORM),
                    new TrainingExample("Popuni polja u dokumentu", Intent.FILL_FORM),
                    new TrainingExample("Napravi formular za registraciju", Intent.FILL_FORM)
            ));
            System.out.println("Nema sacuvanog modela - pocinjem sa osnovnim (seed) treningom.");
        }

        // Stariji sacuvani modeli (pre dodavanja ML ekstrakcije entiteta) nece imati ovaj deo istreniran
        if (!model.isEntityModelTrained()) {
            model.trainEntities(List.of(
                    new EntityTrainingExample("Daj mi platu za sve koji zive u Beogradu", List.of("Beogradu")),
                    new EntityTrainingExample("Pronadji sve o Novak Djokovic", List.of("Novak", "Djokovic")),
                    new EntityTrainingExample("Prikazi mi sve podatke o Pera Peric", List.of("Pera", "Peric")),
                    new EntityTrainingExample("Unesi podatke u tabelu", List.of()),
                    new EntityTrainingExample("Popuni formular za registraciju", List.of()),
                    new EntityTrainingExample("Kreiraj mi izvestaj o Mili Jovanovic", List.of("Mili", "Jovanovic")),
                    new EntityTrainingExample("Ko zivi u Obrenovcu", List.of("Obrenovcu")),
                    new EntityTrainingExample("Pera Peric radi u firmi Microsoft", List.of("Pera", "Peric", "Microsoft")),
                    new EntityTrainingExample("Koja je cena proizvoda u tabeli", List.of()),
                    new EntityTrainingExample("Izvuci mi ime i prezime iz dokumenta", List.of())
            ));
            System.out.println("Model za entitete nije bio treniran - dodat osnovni (seed) trening.");
        }

        return model;
    }
}
