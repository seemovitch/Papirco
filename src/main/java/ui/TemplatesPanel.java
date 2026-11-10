package ui;

import form.CustomTemplateCodec;
import form.Filler;
import form.TemplateArchive;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.stage.Window;
import model.Document;
import utils.docUtils;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

// Panel "Cesti sabloni" desno od ceta: ugradjeni sabloni, sabloni koje je korisnik dodao sa diska i sabloni napravljeni u
// Uredjivacu sablona (uvoz/izvoz .papirco-template). Izdvojeno iz AppWindow (Faza 2 - priprema za komercijalnu upotrebu);
// samo UCITAVANJE izabranog sablona ostaje u prozoru (menja trenutni obrazac), a panel ga trazi preko Host interfejsa.
final class TemplatesPanel {

    interface Host {
        boolean modelAtLeast(int major, int minor);

        void loadBundledTemplate(String resourcePath);

        void loadFormFile(File file, boolean recordInHistory);

        void loadCustomTemplate(TemplateArchive.TemplateEntry entry);

        void log(String text);

        void addHoverLift(Node node, double scale);

        void animateIn(HBox row);

        void attachFileContextMenu(HBox row, File file, Runnable onRemove);

        Window window();

        Stage stage();
    }

    // Sabloni koje je korisnik sam dodao u panel "Cesti sabloni" (apsolutne putanje, po jedna u redu)
    static final Path USER_TEMPLATES_FILE = utils.AppPaths.of("user-templates.dat");

    private final Host host;
    private final VBox templatesBox = new VBox(8);
    private final Map<String, HBox> userTemplateRows = new LinkedHashMap<>();
    private final ScrollPane templatesScroll = new ScrollPane();

    TemplatesPanel(Host host) {
        this.host = host;
    }

    // Panel sa gotovim PDF/DOCX sablonima, desno od cet-a - ista sirina, stil i marginske proporcije kao
    // istorija fajlova (ogledalo sa desne strane). Za sada prazan sa placeholderom; sabloni se dodaju kasnije.
    ScrollPane buildPanel() {
        Label title = new Label("ČESTI ŠABLONI");
        title.getStyleClass().add("history-title");

        Label empty = new Label("Ovde će se pojaviti\ngotovi PDF i DOCX\nšabloni.");
        empty.getStyleClass().add("history-empty");
        empty.setWrapText(true);

        Button addTemplateButton = new Button("+ Dodaj šablon");
        addTemplateButton.getStyleClass().add("panel-action");
        addTemplateButton.setOnAction(e -> chooseUserTemplates());
        VBox header = new VBox(2, title, addTemplateButton);
        // Zorka 1.5: Uredjivac sablona - pravi NOVI sablon klikom, bez pisanja Java koda (vidi TemplateEditorWindow)
        if (host.modelAtLeast(1, 5)) {
            Button newTemplateButton = new Button("+ Novi šablon (uredi)");
            newTemplateButton.getStyleClass().add("panel-action");
            newTemplateButton.setOnAction(e -> openTemplateEditor());
            header.getChildren().add(newTemplateButton);

            Button importTemplateButton = new Button("Uvezi šablon...");
            importTemplateButton.getStyleClass().add("panel-action");
            importTemplateButton.setOnAction(e -> importCustomTemplate());
            header.getChildren().add(importTemplateButton);
        }
        templatesBox.getChildren().addAll(header, empty);
        templatesBox.setPadding(new Insets(16, 26, 16, 16));
        templatesBox.getStyleClass().add("chat-box");

        addTemplateEntry("Nalog za uplatu", "/templates/Nalog_Za_Uplatu.pdf", Document.DocumentType.pdf);
        addTemplateEntry("Priznanica – republička taksa i troškovi posebne usluge", "/templates/Priznanica_Republicka_Taksa_I_Troskovi_Posebne_Usluge.pdf", Document.DocumentType.pdf);
        addTemplateEntry("Zahtev – informacije od javnog značaja", "/templates/Zahtev-Informacije-Od-Javnog-znacaja.docx", Document.DocumentType.docx);
        addTemplateEntry("Zahtev – informacije o lokaciji", "/templates/Zahtev_Za_Informacije_O_Lokaciji.docx", Document.DocumentType.docx);
        addTemplateEntry("Prijava na javni konkurs 2025", "/templates/Prijava-na-javni-konkurs-2025.docx", Document.DocumentType.docx);
        addTemplateEntry("Predlog programa", "/templates/Predlog-programa.docx", Document.DocumentType.docx);
        addTemplateEntry("Prijava – učeničke zadruge 2024", "/templates/Prijava-Javni-poziv-ucenicke-zadruge-osnovne-skole-2024.docx", Document.DocumentType.docx);
        addTemplateEntry("Predlog projekta – učeničke zadruge 2024", "/templates/Predlog-projekta-Javni-poziv-ucenicke-zadruge-osnovne-skole-2024.docx", Document.DocumentType.docx);
        addTemplateEntry("Diploma – radnik meseca", "/templates/diploma.docx", Document.DocumentType.docx);
        addTemplateEntry("Javni poziv – učeničke zadruge 2024 (budžet)", "/templates/Javni-poziv-ucenicke-zadruge-osnovne-skole-2024.xlsx", Document.DocumentType.xlsx);

        loadUserTemplatesFromDisk();
        if (host.modelAtLeast(1, 5)) {
            loadCustomTemplatesFromDisk();
        }
        templatesScroll.setContent(templatesBox);
        templatesScroll.setFitToWidth(true);
        templatesScroll.getStyleClass().add("chat-scroll");
        templatesScroll.setPrefWidth(190);
        templatesScroll.setMinWidth(190);
        templatesScroll.setMaxWidth(190);
        BorderPane.setMargin(templatesScroll, new Insets(16, 16, 16, 0));
        return templatesScroll;
    }

    // Dodaje jedan gotov sablon (ugradjen u aplikaciju kao resurs) u desni panel - isti izgled reda kao u
    // istoriji fajlova. Klik ga ucitava u karticu "Popuni formular", kao da je prevucen sa diska.
    private void addTemplateEntry(String displayName, String resourcePath, Document.DocumentType type) {
        if (templatesBox.getChildren().size() >= 2 && templatesBox.getChildren().get(1).getStyleClass().contains("history-empty")) {
            templatesBox.getChildren().remove(1);
        }

        Circle dot = new Circle(4);
        dot.getStyleClass().add(HistoryController.dotStyleClass(type));

        Label nameLabel = new Label(displayName);
        nameLabel.getStyleClass().add("history-filename");
        nameLabel.setWrapText(true);

        Label metaLabel = new Label(type.name().toUpperCase(Locale.ROOT) + " • Šablon");
        metaLabel.getStyleClass().add("history-meta");

        HBox row = new HBox(8, dot, new VBox(2, nameLabel, metaLabel));
        row.getStyleClass().add("history-item");
        row.setAlignment(Pos.TOP_LEFT);
        row.setOnMouseClicked(e -> host.loadBundledTemplate(resourcePath));
        host.addHoverLift(row, 1.02);

        templatesBox.getChildren().add(row);
        host.animateIn(row);
    }

    // "+ Dodaj sablon" - korisnik bira sopstvene sablone (Word, PDF, Excel) sa diska; ostaju u panelu izmedju
    // pokretanja (USER_TEMPLATES_FILE) i mogu se ukloniti "x" na svom redu. Klik na red ucitava sablon u karticu
    // "Popuni formular", isto kao za ugradjene.
    private void chooseUserTemplates() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(utils.I18n.t("Dodaj šablone"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(utils.I18n.t("Šabloni (Word, PDF, Excel)"), "*.docx", "*.doc", "*.pdf", "*.xlsx", "*.xls"));
        List<File> files = chooser.showOpenMultipleDialog(host.window());
        if (files == null || files.isEmpty()) {
            return;
        }
        for (File file : files) {
            if (!userTemplateRows.containsKey(file.getAbsolutePath())) {
                addUserTemplateEntry(file);
            }
        }
        persistUserTemplates();
        host.log("Dodato šablona: " + files.size());
    }

    private void addUserTemplateEntry(File file) {
        if (templatesBox.getChildren().size() >= 2 && templatesBox.getChildren().get(1).getStyleClass().contains("history-empty")) {
            templatesBox.getChildren().remove(1);
        }
        String key = file.getAbsolutePath();
        Document.DocumentType type = docUtils.determineType(file.getName());

        Circle dot = new Circle(4);
        dot.getStyleClass().add(HistoryController.dotStyleClass(type));

        Label nameLabel = new Label(file.getName());
        nameLabel.getStyleClass().add("history-filename");
        nameLabel.setWrapText(true);

        Label metaLabel = new Label(type.name().toUpperCase(Locale.ROOT) + " • Moj šablon");
        metaLabel.getStyleClass().add("history-meta");

        VBox textColumn = new VBox(2, nameLabel, metaLabel);
        HBox.setHgrow(textColumn, Priority.ALWAYS);

        Button removeButton = new Button("x");
        removeButton.getStyleClass().add("history-delete-button");
        removeButton.setTooltip(new Tooltip("Ukloni iz šablona"));
        removeButton.setOnMouseClicked(evt -> {
            evt.consume();
            HBox r = userTemplateRows.remove(key);
            if (r != null) {
                templatesBox.getChildren().remove(r);
                persistUserTemplates();
            }
        });

        HBox row = new HBox(6, dot, textColumn, removeButton);
        row.getStyleClass().add("history-item");
        row.setAlignment(Pos.CENTER_LEFT);
        row.setOnMouseClicked(e -> {
            if (e.getButton() != MouseButton.PRIMARY) {
                return;
            }
            if (file.isFile()) {
                host.loadFormFile(file, false);
            } else {
                host.log("Šablon više ne postoji na disku: " + file.getAbsolutePath());
            }
        });
        host.attachFileContextMenu(row, file, () -> {
            HBox r = userTemplateRows.remove(key);
            if (r != null) {
                templatesBox.getChildren().remove(r);
                persistUserTemplates();
            }
        });
        host.addHoverLift(row, 1.02);

        templatesBox.getChildren().add(row);
        userTemplateRows.put(key, row);
        host.animateIn(row);
    }

    private void persistUserTemplates() {
        try {
            Files.write(USER_TEMPLATES_FILE, new ArrayList<>(userTemplateRows.keySet()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            host.log(utils.AppLog.warning("lista sopstvenih šablona nije sačuvana", e));
        }
    }

    private void loadUserTemplatesFromDisk() {
        if (!Files.exists(USER_TEMPLATES_FILE)) {
            return;
        }
        try {
            for (String line : Files.readAllLines(USER_TEMPLATES_FILE, StandardCharsets.UTF_8)) {
                File file = new File(line.trim());
                if (!line.isBlank() && file.isFile() && !userTemplateRows.containsKey(file.getAbsolutePath())) {
                    addUserTemplateEntry(file);
                }
            }
        } catch (IOException ignored) {
            // nema sacuvanih sopstvenih sablona
        }
    }

    // Zorka 1.5: otvara Uredjivac sablona (TemplateEditorWindow) - novi sablon koji tamo nastane se odmah
    // pojavljuje u ovom panelu (reloadCustomTemplatesPanel), bez ponovnog pokretanja aplikacije
    private void openTemplateEditor() {
        new TemplateEditorWindow(host.stage(), this::reloadCustomTemplatesPanel).show();
    }

    private void reloadCustomTemplatesPanel() {
        List<TemplateArchive.TemplateEntry> entries = new TemplateArchive().list();
        if (!entries.isEmpty()) {
            addCustomTemplateEntry(entries.get(entries.size() - 1));
        }
    }

    private void loadCustomTemplatesFromDisk() {
        for (TemplateArchive.TemplateEntry entry : new TemplateArchive().list()) {
            addCustomTemplateEntry(entry);
        }
    }

    // Jedan red za korisnicki napravljen sablon (iz TemplateEditorWindow) - isti izgled kao za ugradjene/
    // korisnikom dodate sablone. Klik ekstrahuje njegov prazan izvorni dokument i ucitava ga, isto kao
    // loadBundledTemplate za ugradjene.
    private void addCustomTemplateEntry(TemplateArchive.TemplateEntry entry) {
        if (templatesBox.getChildren().size() >= 2 && templatesBox.getChildren().get(1).getStyleClass().contains("history-empty")) {
            templatesBox.getChildren().remove(1);
        }
        CustomTemplateCodec.CustomTemplate meta = peekMetadata(entry);
        Document.DocumentType type = meta != null && meta.sourceKind() == CustomTemplateCodec.SourceKind.PDF
                ? Document.DocumentType.pdf : Document.DocumentType.docx;

        Circle dot = new Circle(4);
        dot.getStyleClass().add(HistoryController.dotStyleClass(type));

        Label nameLabel = new Label(entry.name());
        nameLabel.getStyleClass().add("history-filename");
        nameLabel.setWrapText(true);

        Label metaLabel = new Label(type.name().toUpperCase(Locale.ROOT) + " • Moj šablon (uređeno)");
        metaLabel.getStyleClass().add("history-meta");

        VBox textColumn = new VBox(2, nameLabel, metaLabel);
        HBox.setHgrow(textColumn, Priority.ALWAYS);

        // Zorka 1.5: izvoz u jedan .papirco-template fajl - ovo ga cini PRENOSIVIM (poslati drugoj osobi/instalaciji)
        Button exportButton = new Button("↗");
        exportButton.getStyleClass().add("history-delete-button");
        exportButton.setTooltip(new Tooltip("Izvezi šablon (za slanje drugima)"));
        exportButton.setOnMouseClicked(evt -> {
            evt.consume();
            exportCustomTemplate(entry);
        });

        HBox row = new HBox(6, dot, textColumn, exportButton);
        row.getStyleClass().add("history-item");
        row.setAlignment(Pos.CENTER_LEFT);
        row.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY) {
                host.loadCustomTemplate(entry);
            }
        });
        host.addHoverLift(row, 1.02);

        templatesBox.getChildren().add(row);
        host.animateIn(row);
    }

    // Kopira registrovani .papirco-template fajl na mesto koje korisnik izabere (podrazumevano Desktop, isti
    // naziv kao Filler koristi za ostale izvoze) - fajl se moze poslati drugoj osobi ili drugoj instalaciji
    // aplikacije, koja ga ucitava preko "Uvezi šablon..." (importCustomTemplate)
    private void exportCustomTemplate(TemplateArchive.TemplateEntry entry) {
        TemplateArchive archive = new TemplateArchive();
        FileChooser chooser = new FileChooser();
        chooser.setTitle(utils.I18n.t("Izvezi šablon"));
        chooser.setInitialDirectory(new Filler().resolveDesktop().toFile());
        chooser.setInitialFileName(entry.name() + " - šablon.papirco-template");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(utils.I18n.t("Papirco šablon"), "*.papirco-template"));
        File target = chooser.showSaveDialog(host.window());
        if (target == null) {
            return;
        }
        try {
            Files.copy(archive.fileFor(entry), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            host.log("Šablon izvezen u: " + target.getAbsolutePath());
        } catch (IOException e) {
            host.log(utils.AppLog.userMessage("izvozu šablona", e));
        }
    }

    // Ucitava .papirco-template fajl koji je NEKO DRUGI napravio (ili koji je ovaj korisnik ranije izvezao) -
    // registruje ga pod njegovim sopstvenim nazivom (iz template.properties) i odmah ga dodaje u panel
    private void importCustomTemplate() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(utils.I18n.t("Uvezi šablon"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(utils.I18n.t("Papirco šablon"), "*.papirco-template"));
        File picked = chooser.showOpenDialog(host.window());
        if (picked == null) {
            return;
        }
        try {
            CustomTemplateCodec.CustomTemplate template = peekMetadataFromFile(picked.toPath());
            if (template == null) {
                host.log("Fajl nije važeći .papirco-template: " + picked.getName());
                return;
            }
            TemplateArchive archive = new TemplateArchive();
            TemplateArchive.TemplateEntry entry = archive.register(template.displayName(),
                    TemplateArchive.fileNameFor(template.displayName() + "-" + System.currentTimeMillis()));
            Files.copy(picked.toPath(), archive.fileFor(entry), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            addCustomTemplateEntry(entry);
            host.log("Šablon uvezen: " + entry.name());
        } catch (IOException e) {
            host.log(utils.AppLog.userMessage("uvozu šablona", e));
        }
    }

    static CustomTemplateCodec.CustomTemplate peekMetadataFromFile(Path papircoTemplateFile) {
        try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(papircoTemplateFile.toFile())) {
            java.util.zip.ZipEntry propsEntry = zip.getEntry("template.properties");
            if (propsEntry == null) {
                return null;
            }
            java.util.Properties props = new java.util.Properties();
            try (java.io.InputStreamReader r = new java.io.InputStreamReader(zip.getInputStream(propsEntry), StandardCharsets.UTF_8)) {
                props.load(r);
            }
            return CustomTemplateCodec.decode(props);
        } catch (IOException e) {
            return null;
        }
    }

    // Cita SAMO template.properties iz .papirco-template zip-a (ne raspakuje izvorni dokument) - dovoljno za
    // prikaz u panelu i za prepoznavanje naziva/nadimaka u cet poruci, bez skupog raspakivanja pri svakom upitu
    static CustomTemplateCodec.CustomTemplate peekMetadata(TemplateArchive.TemplateEntry entry) {
        return peekMetadataFromFile(new TemplateArchive().fileFor(entry));
    }
}
