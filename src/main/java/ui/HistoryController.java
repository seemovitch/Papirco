package ui;

import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Alert.AlertType;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tooltip;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Circle;
import model.Document;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

// Istorija ucitanih fajlova (panel levo od ceta). Izdvojeno iz AppWindow (Faza 2 - priprema za komercijalnu upotrebu);
// sa prozorom komunicira samo preko Host interfejsa, kao LearningController.
//
// Jedan red po JEDINSTVENOM fajlu (po apsolutnoj putanji). Ponovni pristup istom fajlu ne dodaje duplikat - postojeci
// red se samo pomera na vrh (najsvezije prvo). Cuva se na disk (HISTORY_FILE) pri svakoj izmeni i ucitava pri
// pokretanju - "pamti se" izmedju sesija. Svaki red ima kantu za smece za rucno uklanjanje iz istorije (ne dira
// ucitani dokument u memoriji).
final class HistoryController {

    interface Host {
        void loadDocumentFile(File file);

        void loadFormFile(File file);

        void log(String text);

        void ui(Runnable action);

        void addHoverLift(Node node, double scale);

        void animateIn(HBox row);

        void attachFileContextMenu(HBox row, File file, Runnable onRemove);
    }

    static final Path HISTORY_FILE = utils.AppPaths.of("file-history.dat");
    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");

    private record HistoryEntry(String path, Document.DocumentType type, boolean isTemplate, long timeMillis) {
    }

    private final Host host;
    private final Path file;
    private final VBox historyBox = new VBox(8);
    private final ScrollPane historyScroll = new ScrollPane();
    private final Map<String, HBox> historyRowsByPath = new LinkedHashMap<>();
    private final List<HistoryEntry> historyEntries = new ArrayList<>();

    HistoryController(Host host) {
        this(host, HISTORY_FILE);
    }

    HistoryController(Host host, Path file) {
        this.host = host;
        this.file = file;
    }

    ScrollPane buildPanel() {
        Label title = new Label("ISTORIJA FAJLOVA");
        title.getStyleClass().add("history-title");

        Button clearHistoryButton = new Button("Obriši sve");
        clearHistoryButton.getStyleClass().addAll("panel-action", "panel-action-danger");
        clearHistoryButton.setOnAction(e -> clear());
        historyBox.getChildren().addAll(new VBox(2, title, clearHistoryButton), emptyLabel());
        historyBox.setPadding(new Insets(16, 26, 16, 16));
        historyBox.getStyleClass().add("chat-box");

        historyScroll.setContent(historyBox);
        historyScroll.setFitToWidth(true);
        historyScroll.getStyleClass().add("chat-scroll");
        historyScroll.setPrefWidth(190);
        historyScroll.setMinWidth(190);
        historyScroll.setMaxWidth(190);
        BorderPane.setMargin(historyScroll, new Insets(16, 0, 16, 16));
        loadFromDisk();
        return historyScroll;
    }

    private static Label emptyLabel() {
        Label empty = new Label("Ovde će se pojaviti\nučitani fajlovi.");
        empty.getStyleClass().add("history-empty");
        empty.setWrapText(true);
        return empty;
    }

    // Red je KLIKABILAN - ponovo ucitava TACNO taj fajl u odgovarajucu karticu (isTemplate bira izmedju
    // "Popuni formular" i "Izvuci informacije"), tako da istorija sluzi i kao brz pristup ranije koriscenim
    // fajlovima, ne samo kao log. Fajl se prepoznaje po APSOLUTNOJ PUTANJI - ponovni pristup istom fajlu ne
    // pravi duplikat, nego samo POMERA postojeci red na vrh (najsvezije prvo), sa osvezenim vremenom.
    void add(File file, Document.DocumentType type, boolean isTemplate) {
        long now = System.currentTimeMillis();
        host.ui(() -> {
            insertRow(file, type, isTemplate, now);
            persist();
        });
    }

    // Broj redova u istoriji (za testove i poruke)
    int size() {
        return historyEntries.size();
    }

    // Gradi/pomera red u UI i beleži ga u historyEntries, BEZ upisa na disk - koristi se i pri obnavljanju
    // sacuvane istorije pri pokretanju (gde se originalno vreme cuva nepromenjeno, umesto da se stavi "sada")
    private void insertRow(File file, Document.DocumentType type, boolean isTemplate, long timeMillis) {
        if (historyBox.getChildren().size() >= 2 && historyBox.getChildren().get(1).getStyleClass().contains("history-empty")) {
            historyBox.getChildren().remove(1);
        }

        String key = file.getAbsolutePath();
        HBox existing = historyRowsByPath.remove(key);
        if (existing != null) {
            historyBox.getChildren().remove(existing);
            historyEntries.removeIf(entry -> entry.path().equals(key));
        }

        String kindLabel = isTemplate ? "Šablon" : "Podaci";
        Consumer<File> reloadAction = isTemplate ? host::loadFormFile : host::loadDocumentFile;

        Circle dot = new Circle(4);
        dot.getStyleClass().add(dotStyleClass(type));

        Label nameLabel = new Label(file.getName());
        nameLabel.getStyleClass().add("history-filename");
        nameLabel.setWrapText(true);

        Label metaLabel = new Label(kindLabel + " • " + formatTime(timeMillis));
        metaLabel.getStyleClass().add("history-meta");

        VBox textColumn = new VBox(2, nameLabel, metaLabel);
        HBox.setHgrow(textColumn, Priority.ALWAYS);

        // Kanta za smece - uklanja SAMO ovaj red iz istorije (ucitani dokument/sablon u memoriji ostaje netaknut).
        // Klik se konzumira da ne bi PROSLEDIO na red (koji bi inace ponovo ucitao fajl umesto da ga ukloni).
        // Obican ASCII karakter (ne Unicode simbol) - neki Unicode simboli (npr. "✕", "🗑") se na nekim
        // sistemima/fontovima ne prikazuju (prazna "tofu" polja umesto znaka)
        Button deleteButton = new Button("x");
        deleteButton.getStyleClass().add("history-delete-button");
        deleteButton.setTooltip(new Tooltip("Ukloni iz istorije"));
        deleteButton.setOnMouseClicked(evt -> {
            evt.consume();
            remove(key);
        });

        HBox row = new HBox(6, dot, textColumn, deleteButton);
        row.getStyleClass().add("history-item");
        row.setAlignment(Pos.CENTER_LEFT);
        row.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY) {
                reloadAction.accept(file);
            }
        });
        host.attachFileContextMenu(row, file, () -> remove(key));
        host.addHoverLift(row, 1.02);

        // Indeks 1 = odmah posle naslova "ISTORIJA FAJLOVA" - najsvezije UVEK na vrhu liste
        historyBox.getChildren().add(1, row);
        historyRowsByPath.put(key, row);
        historyEntries.add(0, new HistoryEntry(key, type, isTemplate, timeMillis));
        host.animateIn(row);
        Platform.runLater(() -> historyScroll.setVvalue(0.0));
    }

    // "Obrisi sve" u zaglavlju istorije - trazi POTVRDU (nepovratno), pa prazni celu listu i sacuvani fajl.
    // Ucitani dokumenti/sabloni u memoriji ostaju netaknuti (kao i kod uklanjanja jednog reda).
    private void clear() {
        if (historyEntries.isEmpty()) {
            return;
        }
        Alert confirm = new Alert(AlertType.CONFIRMATION);
        confirm.setTitle(utils.I18n.t("Brisanje istorije"));
        confirm.setHeaderText(null);
        confirm.setContentText("Obrisati celu istoriju fajlova (" + historyEntries.size() + ")?\nOvo se ne može poništiti. "
                + "Sami fajlovi na disku i trenutno učitani dokumenti ostaju netaknuti.");
        Optional<ButtonType> answer = confirm.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK) {
            return;
        }
        for (HBox row : historyRowsByPath.values()) {
            historyBox.getChildren().remove(row);
        }
        historyRowsByPath.clear();
        historyEntries.clear();
        historyBox.getChildren().add(1, emptyLabel());
        persist();
        host.log("Istorija fajlova je obrisana.");
    }

    // Uklanja jedan red iz istorije (klik na kantu za smece) - samo iz liste za brz pristup, ucitani
    // dokument/sablon u memoriji se ne dira. Izmena se odmah upisuje na disk.
    void remove(String path) {
        HBox row = historyRowsByPath.remove(path);
        if (row == null) {
            return;
        }
        historyBox.getChildren().remove(row);
        historyEntries.removeIf(entry -> entry.path().equals(path));
        if (historyEntries.isEmpty()) {
            historyBox.getChildren().add(1, emptyLabel());
        }
        persist();
    }

    // Cuva istoriju na disk (putanja\ttip\tisTemplate\tvreme po redu, najnovije prvo) - greska pri pisanju se
    // samo zabelezi u cet, ne prekida rad aplikacije
    private void persist() {
        List<String> lines = new ArrayList<>();
        for (HistoryEntry entry : historyEntries) {
            lines.add(entry.path() + "\t" + entry.type().name() + "\t" + entry.isTemplate() + "\t" + entry.timeMillis());
        }
        try {
            Files.write(file, lines, StandardCharsets.UTF_8);
        } catch (IOException e) {
            host.log(utils.AppLog.warning("istorija fajlova nije sačuvana", e));
        }
    }

    // Ucitava sacuvanu istoriju sa prethodnog pokretanja - tako istorija "pamti sebe" izmedju sesija. Redovi
    // ciji fajl vise ne postoji na disku (premesten/obrisan u medjuvremenu) se tiho preskacu i izbace iz
    // sacuvane liste pri sledecem pisanju.
    private void loadFromDisk() {
        if (!Files.exists(file)) {
            return;
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException e) {
            utils.AppLog.error("Istorija fajlova nije učitana", e);
            return;
        }
        boolean skippedAny = false;
        // Fajl je zapisan najnovije-prvo; ucitava se OBRNUTIM redosledom da insertRow (koji uvek dodaje
        // na vrh) rekonstruise TACNO isti redosled
        for (int i = lines.size() - 1; i >= 0; i--) {
            String[] parts = lines.get(i).split("\t", 4);
            if (parts.length != 4) {
                skippedAny = true;
                continue;
            }
            File entryFile = new File(parts[0]);
            if (!entryFile.isFile()) {
                skippedAny = true;
                continue;
            }
            try {
                Document.DocumentType type = Document.DocumentType.valueOf(parts[1]);
                boolean isTemplate = Boolean.parseBoolean(parts[2]);
                long timeMillis = Long.parseLong(parts[3]);
                insertRow(entryFile, type, isTemplate, timeMillis);
            } catch (IllegalArgumentException e) {
                skippedAny = true;
            }
        }
        if (skippedAny) {
            persist();
        }
    }

    private static String formatTime(long timeMillis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(timeMillis), ZoneId.systemDefault())
                .toLocalTime().format(TIME_FORMAT);
    }

    // Boja tacke po vrsti fajla - deli se sa panelom sablona
    static String dotStyleClass(Document.DocumentType type) {
        return switch (type) {
            case xlsx, xls -> "dot-xls";
            case pdf -> "dot-pdf";
            default -> "dot-doc";
        };
    }
}
