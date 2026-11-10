package ui;

//Prozor za rucno pravljenje novog sablona (Zorka 1.5): korisnik otvara PRAZAN dokument (.docx ili .pdf),
//alat prikazuje njegovu strukturu (DocumentStructureScanner za docx, stvarna AcroForm polja za pdf), korisnik
//klikom bira koje polje gde ide i kog je "tipa" (DocxFormTemplates.Kind), unosi naziv i nadimke sablona, i
//cuva - sve ide kroz CustomTemplateCodec/CustomTemplatePackage/TemplateArchive iz Phase 1/2, bez ijedne izmene
//postojeceg DocxFormFiller/DocxFormReader motora (Definition/Field su isti zapisi koje oni vec razumeju).
//Metodi sa sufiksom "ForTest" su namerno package-private (ne private) - isti kod koji pokrece stvarni klik
//na dugme/red, da testovi mogu da pokrenu CEO tok (otvori->izaberi->sacuvaj) bez refleksije.
//made by: @seemovitch

import form.CustomTemplateCodec;
import form.CustomTemplateCodec.CustomTemplate;
import form.CustomTemplateCodec.PdfField;
import form.CustomTemplatePackage;
import form.DocumentStructureScanner;
import form.DocumentStructureScanner.Block;
import form.DocxFormTemplates.Definition;
import form.DocxFormTemplates.Field;
import form.DocxFormTemplates.Kind;
import form.Filler;
import form.TemplateArchive;
import form.TemplateArchive.TemplateEntry;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import org.apache.poi.xwpf.usermodel.XWPFDocument;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class TemplateEditorWindow {

    private enum SourceKind { NONE, DOCX, PDF }

    private record ConfiguredField(Kind kind, String label, String pattern, int count, String spec) {
    }

    private final Stage stage = new Stage();
    private final Stage owner;
    private final Runnable onTemplateSaved;

    private SourceKind sourceKind = SourceKind.NONE;
    private Path sourceFile;
    private List<Block> blocks = new ArrayList<>();
    private final Map<Integer, ConfiguredField> configuredByBlockIndex = new LinkedHashMap<>();
    private int selectedBlockIndex = -1;

    private List<String> pdfRawFieldNames = new ArrayList<>();
    private final Map<Integer, String> pdfLabels = new LinkedHashMap<>();
    private final Map<Integer, String> pdfSpecs = new LinkedHashMap<>();

    // ---- UI kontrole (package-private radi testova) ------------------------------------------------------------
    final TextField nameField = new TextField();
    final TextField nicknamesField = new TextField();
    final ComboBox<String> identityFieldCombo = new ComboBox<>();
    final Button openButton = new Button("Otvori prazan dokument...");
    final Button saveButton = new Button("Sačuvaj šablon");
    final Label statusLabel = new Label();

    // DOCX inspektor
    final VBox blockListBox = new VBox(4);
    final ComboBox<Kind> kindCombo = new ComboBox<>();
    final TextField labelField = new TextField();
    final TextField patternField = new TextField();
    final Spinner<Integer> countSpinner = new Spinner<>(1, 20, 1);
    final TextField specField = new TextField();
    final Button confirmFieldButton = new Button("Dodaj / ažuriraj polje");

    // PDF inspektor (jedan red po stvarnom AcroForm polju)
    final VBox pdfFieldsBox = new VBox(4);

    public TemplateEditorWindow(Stage owner, Runnable onTemplateSaved) {
        this.owner = owner;
        this.onTemplateSaved = onTemplateSaved;
    }

    public void show() {
        stage.initOwner(owner);
        stage.initModality(Modality.APPLICATION_MODAL);
        stage.setTitle("Uredi šablone");

        Label title = new Label("Novi sablon");
        title.getStyleClass().add("settings-title");

        openButton.getStyleClass().add("send-button");
        openButton.setOnAction(e -> onOpenClicked());

        VBox docxPane = buildDocxPane();
        VBox pdfPane = buildPdfPane();
        pdfPane.setVisible(false);
        pdfPane.setManaged(false);

        VBox metaPane = buildMetaPane();

        saveButton.getStyleClass().add("send-button");
        saveButton.setOnAction(e -> onSaveClicked());

        VBox root = new VBox(14, title, openButton, docxPane, pdfPane, metaPane, statusLabel, saveButton);
        root.getStyleClass().add("settings-panel");
        root.setPadding(new Insets(20));

        ScrollPane scroll = new ScrollPane(root);
        scroll.setFitToWidth(true);
        scroll.getStyleClass().add("chat-scroll");

        Scene scene = new Scene(scroll, 820, 640);
        scene.getStylesheets().add(getClass().getResource("/ui/app.css").toExternalForm());
        stage.setScene(scene);

        // docxPane/pdfPane vidljivost se menja na osnovu sourceKind nakon otvaranja fajla
        this.docxPane = docxPane;
        this.pdfPane = pdfPane;

        stage.show();
    }

    void closeForTest() {
        stage.close();
    }

    // referenca da onOpenClicked moze da prebaci vidljivost izmedju docx/pdf panela
    private VBox docxPane;
    private VBox pdfPane;

    private VBox buildDocxPane() {
        kindCombo.setMaxWidth(Double.MAX_VALUE);
        labelField.setPromptText("Naziv polja (npr. \"Ime i prezime\")");
        patternField.setPromptText("Regex (opciono, podrazumevano _{3,})");
        specField.setPromptText("{KOLONA} iz baze (opciono)");
        confirmFieldButton.setOnAction(e -> confirmFieldForTest());

        HBox patternRow = new HBox(8, new Label("Regex:"), patternField, new Label("Broj linija:"), countSpinner);
        patternRow.setAlignment(Pos.CENTER_LEFT);

        VBox inspector = new VBox(8,
                new Label("Izabrano:"), kindCombo, labelField, patternRow, specField, confirmFieldButton);
        inspector.getStyleClass().add("settings-panel");
        inspector.setPadding(new Insets(10));

        ScrollPane blockScroll = new ScrollPane(blockListBox);
        blockScroll.setFitToWidth(true);
        blockScroll.setPrefHeight(300);
        blockScroll.getStyleClass().add("chat-scroll");

        HBox split = new HBox(12, blockScroll, inspector);
        HBox.setHgrow(blockScroll, Priority.ALWAYS);
        HBox.setHgrow(inspector, Priority.ALWAYS);
        return new VBox(8, new Label("Blokovi u dokumentu (klikni da izabereš):"), split);
    }

    private VBox buildPdfPane() {
        ScrollPane scroll = new ScrollPane(pdfFieldsBox);
        scroll.setFitToWidth(true);
        scroll.setPrefHeight(300);
        scroll.getStyleClass().add("chat-scroll");
        return new VBox(8, new Label("Polja prepoznata u PDF-u (upiši prijateljski naziv za svako koje želiš da koristiš):"), scroll);
    }

    private VBox buildMetaPane() {
        nameField.setPromptText("Naziv šablona (npr. \"Zahtev za uplatu članarine\")");
        nicknamesField.setPromptText("Nadimci, odvojeni zarezom (npr. \"zahtev, uplata članarine\")");
        identityFieldCombo.setPromptText("Glavno polje (za pretragu/naziv fajla)");
        identityFieldCombo.setMaxWidth(Double.MAX_VALUE);
        return new VBox(8, new Label("Naziv šablona:"), nameField, new Label("Nadimci:"), nicknamesField,
                new Label("Glavno polje:"), identityFieldCombo);
    }

    // ---- Otvaranje dokumenta -------------------------------------------------------------------------------------

    private void onOpenClicked() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(utils.I18n.t("Word ili PDF"), "*.docx", "*.pdf"));
        File picked = chooser.showOpenDialog(stage);
        if (picked == null) {
            return;
        }
        try {
            if (picked.getName().toLowerCase(Locale.ROOT).endsWith(".pdf")) {
                openPdfForTest(picked);
            } else {
                openDocxForTest(picked);
            }
        } catch (IOException ex) {
            statusLabel.setText("Greška pri otvaranju: " + ex.getMessage());
        }
    }

    void openDocxForTest(File file) throws IOException {
        try (FileInputStream in = new FileInputStream(file); XWPFDocument doc = new XWPFDocument(in)) {
            blocks = DocumentStructureScanner.scan(doc);
        }
        sourceFile = file.toPath();
        sourceKind = SourceKind.DOCX;
        configuredByBlockIndex.clear();
        selectedBlockIndex = -1;
        if (docxPane != null) {
            docxPane.setVisible(true);
            docxPane.setManaged(true);
            pdfPane.setVisible(false);
            pdfPane.setManaged(false);
        }
        renderBlockList();
        statusLabel.setText("Otvoreno: " + file.getName() + " (" + blocks.size() + " blokova)");
    }

    void openPdfForTest(File file) throws IOException {
        pdfRawFieldNames = new Filler().readPdfFormFields(file.getAbsolutePath());
        sourceFile = file.toPath();
        sourceKind = SourceKind.PDF;
        pdfLabels.clear();
        pdfSpecs.clear();
        if (docxPane != null) {
            pdfPane.setVisible(true);
            pdfPane.setManaged(true);
            docxPane.setVisible(false);
            docxPane.setManaged(false);
        }
        renderPdfFieldList();
        statusLabel.setText(pdfRawFieldNames.isEmpty()
                ? "Otvoreno: " + file.getName() + " - nema pravih formularskih polja (skeniran/ravan PDF, nije podržano u ovoj verziji)."
                : "Otvoreno: " + file.getName() + " (" + pdfRawFieldNames.size() + " polja)");
    }

    // ---- DOCX blokovi ---------------------------------------------------------------------------------------------

    private void renderBlockList() {
        blockListBox.getChildren().clear();
        for (int i = 0; i < blocks.size(); i++) {
            int index = i;
            Block b = blocks.get(i);
            boolean configured = configuredByBlockIndex.containsKey(index);
            String prefix = b.type() == DocumentStructureScanner.BlockType.CELL
                    ? "[T" + b.table() + " R" + b.row() + " K" + b.col() + "] " : "";
            String mark = configured ? "✓ " : "";
            Label row = new Label(mark + prefix + shorten(b.text()));
            row.getStyleClass().add("history-item");
            if (configured) {
                row.setStyle("-fx-text-fill: #7fd17f;");
            }
            row.setOnMouseClicked(e -> selectBlockForTest(index));
            blockListBox.getChildren().add(row);
        }
    }

    private String shorten(String text) {
        String t = text.replace("\n", " ");
        return t.length() > 60 ? t.substring(0, 60) + "…" : t;
    }

    void selectBlockForTest(int index) {
        selectedBlockIndex = index;
        Block b = blocks.get(index);
        kindCombo.getItems().setAll(b.suggestedKinds());
        ConfiguredField existing = configuredByBlockIndex.get(index);
        if (existing != null) {
            kindCombo.setValue(existing.kind());
            labelField.setText(existing.label());
            patternField.setText(existing.pattern() == null ? "" : existing.pattern());
            countSpinner.getValueFactory().setValue(Math.max(1, existing.count()));
            specField.setText(existing.spec() == null ? "" : existing.spec());
        } else {
            kindCombo.setValue(b.suggestedKinds().isEmpty() ? null : b.suggestedKinds().get(0));
            labelField.setText(b.type() == DocumentStructureScanner.BlockType.PARAGRAPH ? shorten(b.text()) : "");
            patternField.setText("");
            countSpinner.getValueFactory().setValue(Math.max(1, b.underscoreLinesBelow()));
            specField.setText("");
        }
    }

    void chooseKindForTest(Kind kind) {
        kindCombo.setValue(kind);
    }

    void setLabelForTest(String label) {
        labelField.setText(label);
    }

    void setPatternForTest(String pattern) {
        patternField.setText(pattern);
    }

    void setCountForTest(int count) {
        countSpinner.getValueFactory().setValue(count);
    }

    void setSpecForTest(String spec) {
        specField.setText(spec);
    }

    void confirmFieldForTest() {
        if (selectedBlockIndex < 0) {
            statusLabel.setText("Izaberi prvo blok iz liste.");
            return;
        }
        Kind kind = kindCombo.getValue();
        String label = labelField.getText() == null ? "" : labelField.getText().trim();
        if (kind == null || label.isEmpty()) {
            statusLabel.setText("Izaberi tip polja i unesi naziv pre dodavanja.");
            return;
        }
        String pattern = patternField.getText() == null ? "" : patternField.getText().trim();
        String spec = specField.getText() == null ? "" : specField.getText().trim();
        configuredByBlockIndex.put(selectedBlockIndex,
                new ConfiguredField(kind, label, pattern.isEmpty() ? null : pattern, countSpinner.getValue(), spec.isEmpty() ? null : spec));
        renderBlockList();
        refreshIdentityFieldChoices();
        statusLabel.setText("Polje \"" + label + "\" dodato/ažurirano.");
    }

    // ---- PDF polja --------------------------------------------------------------------------------------------

    private void renderPdfFieldList() {
        pdfFieldsBox.getChildren().clear();
        for (int i = 0; i < pdfRawFieldNames.size(); i++) {
            int index = i;
            String rawName = pdfRawFieldNames.get(i);
            TextField labelInput = new TextField(pdfLabels.getOrDefault(index, ""));
            labelInput.setPromptText("Prijateljski naziv");
            labelInput.textProperty().addListener((obs, was, now) -> {
                pdfLabels.put(index, now);
                refreshIdentityFieldChoices();
            });
            TextField specInput = new TextField(pdfSpecs.getOrDefault(index, ""));
            specInput.setPromptText("{KOLONA} (opciono)");
            specInput.textProperty().addListener((obs, was, now) -> pdfSpecs.put(index, now));
            HBox row = new HBox(8, new Label(rawName), labelInput, specInput);
            row.setAlignment(Pos.CENTER_LEFT);
            pdfFieldsBox.getChildren().add(row);
        }
    }

    void setPdfFieldLabelForTest(int rawIndex, String label) {
        pdfLabels.put(rawIndex, label);
        refreshIdentityFieldChoices();
    }

    void setPdfFieldSpecForTest(int rawIndex, String spec) {
        pdfSpecs.put(rawIndex, spec);
    }

    // ---- Zajednicko -------------------------------------------------------------------------------------------

    private void refreshIdentityFieldChoices() {
        List<String> labels = new ArrayList<>();
        if (sourceKind == SourceKind.DOCX) {
            for (ConfiguredField f : configuredByBlockIndex.values()) {
                labels.add(f.label());
            }
        } else if (sourceKind == SourceKind.PDF) {
            for (String label : pdfLabels.values()) {
                if (label != null && !label.isBlank()) {
                    labels.add(label);
                }
            }
        }
        String previous = identityFieldCombo.getValue();
        identityFieldCombo.getItems().setAll(labels);
        if (previous != null && labels.contains(previous)) {
            identityFieldCombo.setValue(previous);
        } else if (!labels.isEmpty()) {
            identityFieldCombo.setValue(labels.get(0));
        }
    }

    void setDisplayNameForTest(String name) {
        nameField.setText(name);
    }

    void setNicknamesForTest(String nicknames) {
        nicknamesField.setText(nicknames);
    }

    void setIdentityFieldForTest(String label) {
        identityFieldCombo.setValue(label);
    }

    private void onSaveClicked() {
        try {
            TemplateEntry entry = saveTemplateForTest();
            if (entry != null) {
                statusLabel.setText("Šablon sačuvan: " + entry.name());
                if (onTemplateSaved != null) {
                    onTemplateSaved.run();
                }
            }
        } catch (IOException ex) {
            statusLabel.setText("Greška pri čuvanju: " + ex.getMessage());
        }
    }

    // Vraca registrovanu stavku, ili null ako validacija nije prosla (poruka je vec postavljena u statusLabel)
    TemplateEntry saveTemplateForTest() throws IOException {
        String displayName = nameField.getText() == null ? "" : nameField.getText().trim();
        if (displayName.isEmpty()) {
            statusLabel.setText("Unesi naziv šablona pre čuvanja.");
            return null;
        }
        if (sourceKind == SourceKind.NONE || sourceFile == null) {
            statusLabel.setText("Otvori prazan dokument pre čuvanja.");
            return null;
        }
        List<String> nicknames = parseNicknames(nicknamesField.getText());
        String identityField = identityFieldCombo.getValue();

        CustomTemplate template;
        String sourceFileName;
        if (sourceKind == SourceKind.DOCX) {
            if (configuredByBlockIndex.isEmpty()) {
                statusLabel.setText("Dodaj bar jedno polje pre čuvanja.");
                return null;
            }
            List<Field> fields = new ArrayList<>();
            for (Map.Entry<Integer, ConfiguredField> e : configuredByBlockIndex.entrySet()) {
                Block block = blocks.get(e.getKey());
                fields.add(buildField(block, e.getValue()));
            }
            sourceFileName = "source.docx";
            template = CustomTemplate.docx(displayName, nicknames, sourceFileName, new Definition(fields, identityField));
        } else {
            List<PdfField> fields = new ArrayList<>();
            for (int i = 0; i < pdfRawFieldNames.size(); i++) {
                String label = pdfLabels.get(i);
                if (label == null || label.isBlank()) {
                    continue;
                }
                fields.add(new PdfField(label.trim(), pdfRawFieldNames.get(i), blankToNull(pdfSpecs.get(i))));
            }
            if (fields.isEmpty()) {
                statusLabel.setText("Unesi bar jedan prijateljski naziv pre čuvanja.");
                return null;
            }
            sourceFileName = "source.pdf";
            template = CustomTemplate.pdf(displayName, nicknames, sourceFileName, identityField, fields);
        }

        TemplateArchive archive = new TemplateArchive();
        String fileName = TemplateArchive.fileNameFor(displayName + "-" + System.currentTimeMillis());
        TemplateEntry entry = archive.register(displayName, fileName);
        CustomTemplatePackage.write(archive.fileFor(entry), template, sourceFile);
        return entry;
    }

    private Field buildField(Block block, ConfiguredField cf) {
        String pattern = switch (cf.kind()) {
            case CELL_REGEX, REGEX -> (cf.pattern() == null || cf.pattern().isBlank()) ? "_{3,}" : cf.pattern();
            default -> null;
        };
        int count = cf.kind() == Kind.UNDERSCORE_LINES ? cf.count() : 0;
        if (block.type() == DocumentStructureScanner.BlockType.CELL) {
            return new Field(cf.label(), cf.kind(), null, pattern, block.table(), block.row(), block.col(), count, cf.spec());
        }
        return new Field(cf.label(), cf.kind(), block.text(), pattern, 0, 0, 0, count, cf.spec());
    }

    private static List<String> parseNicknames(String raw) {
        if (raw == null || raw.isBlank()) {
            return List.of();
        }
        List<String> out = new ArrayList<>();
        for (String part : raw.split(",")) {
            String trimmed = part.trim();
            if (!trimmed.isEmpty()) {
                out.add(trimmed);
            }
        }
        return out;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s;
    }
}
