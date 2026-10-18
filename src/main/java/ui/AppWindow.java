package ui;

//JavaFX graficki interfejs - prevuci ili dodaj fajlove (dokument/sablon) i pisi prompt, bez konzole
//made by: @seemovitch

import agent.AIInfoExtractor;
import agent.AIModel;
import agent.AIModel.TrainingExample;
import agent.IntentClassifier.Intent;
import agent.EntityCorpus;
import agent.IntentCorpus;
import agent.Learner;
import agent.LearningLog;
import agent.ModelArchive;
import agent.ParsedQuery;
import agent.PromptFormData;
import agent.PromptRouter;
import agent.TableJoiner;
import form.CustomTemplateCodec;
import form.CustomTemplatePackage;
import form.DocxFormTemplates;
import form.Filler;
import form.PdfTemplateFields;
import form.RuntimeTemplateRegistry;
import form.TemplateArchive;
import javafx.animation.FadeTransition;
import javafx.animation.ParallelTransition;
import javafx.animation.ScaleTransition;
import javafx.animation.TranslateTransition;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Alert.AlertType;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Slider;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.input.KeyCode;
import javafx.scene.input.MouseButton;
import javafx.scene.input.TransferMode;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.scene.shape.Rectangle;
import javafx.stage.FileChooser;
import javafx.stage.Modality;
import javafx.stage.Stage;
import javafx.stage.StageStyle;
import javafx.util.Duration;
import model.Document;
import model.DocumentData;
import model.FormTemplate;
import model.TableData;
import service.DocumentService;
import utils.docUtils;
import utils.grammarUtils;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Collectors;

public class AppWindow extends Application {

    // Vise popunjenih fajlova od ovoga odjednom trazi potvrdu korisnika
    private static final int MAX_FORMS_WITHOUT_CONFIRM = 20;
    // Koliko dokumenata se moze imati prikaceno (spojeno) odjednom preko dugmeta "+" levo od prompt polja
    private static final int MAX_ATTACHED_DOCUMENTS = 3;
    private static final java.util.regex.Pattern ZORKA_NAME = java.util.regex.Pattern.compile("(?i)^Zorka\\s+(\\d+)\\.(\\d+)$");
    // Fajl u koji se cuva istorija ucitanih fajlova - istorija tako prezivljava ponovno pokretanje aplikacije
    private static final Path HISTORY_FILE = Path.of("file-history.dat");
    // Sabloni koje je korisnik sam dodao u panel "Cesti sabloni" (apsolutne putanje, po jedna u redu)
    private static final Path USER_TEMPLATES_FILE = Path.of("user-templates.dat");
    private static final Path SETTINGS_FILE = Path.of("settings.dat");
    // stari zapis povratnih informacija (pre dnevnika ucenja) - samo se jednom uveze u LEARNING_LOG
    private static final Path FEEDBACK_FILE = Path.of("feedback.tsv");
    // Dnevnik ucenja (vidi agent.LearningLog): svaka povratna informacija, sa tumacenjem upita i statusom lekcije - model
    // namere se iz njega moze napraviti iznova (korpus + aktivne lekcije), pa ucenje prezivi novu verziju korpusa
    private static final LearningLog LEARNING_LOG = new LearningLog(Path.of("learning-log.tsv"));
    // Velicina teksta poruka asistenta (px) - najmanja je dosadasnja velicina, najveca tek malo veca
    private static final int MIN_FONT_SIZE = 14;
    private static final int MAX_FONT_SIZE = 17;

    private static final double CARD_WIDTH = 430;
    private static final double CARD_HEIGHT = 150;
    private static final double CARD_CUT = 32;

    private static final DateTimeFormatter TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm");
    private static final String ASSISTANT_NAME = "Asistent";
    // Odgovor kad prompt ne trazi nista sto asistent ume (nije pitanje o podacima, obrazac, izmena tabele...)
    static final String UNSURE_REPLY = "Nisam siguran da mogu to da uradim.";

    // Sav tezak posao (citanje fajlova, pretraga, popunjavanje) ide na JEDNU pozadinsku nit, da prozor ne zamrzne.
    // Dok ona radi (busy), sve sto menja stanje (novi prompt, ucitavanje fajla, promena modela...) se odbija porukom -
    // tako pozadinska nit i UI nikad ne diraju isto stanje u isto vreme. busy se menja samo na JavaFX niti.
    private final java.util.concurrent.ExecutorService worker = java.util.concurrent.Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "papirco-worker");
        t.setDaemon(true);
        return t;
    });
    private boolean busy;
    // Postavlja runAction kad prompt nije bio nesto sto asistent ume - tada se ne pita "Da li je ovo bilo uspesno?"
    private boolean lastActionUnsure;
    // Tumacenje poslednjeg upita (vidi handleExtraction) - prikazuje se korisniku i upisuje u dnevnik ucenja uz odgovor
    private volatile ParsedQuery lastInterpretation;
    private Button sendButton;

    private AIModel model;
    private AIInfoExtractor extractor;
    private PromptRouter router;
    // Arhiva poznatih verzija modela ("Zorka 1.0"...) i verzija koja je trenutno AKTIVNA (prikazana u meniju
    // modela, levo dole) - svaka verzija je zaseban .bin fajl u models/ (vidi agent.ModelArchive)
    private final ModelArchive modelArchive = new ModelArchive();
    private ModelArchive.ModelEntry currentModelEntry;

    private DocumentData currentDocument;
    private Document.DocumentType currentDocumentType;
    private String currentDocumentFileName;
    // Fajl ("...- dopuna - ...") napravljen PRVOM izmenom preko cet-a nad ucitanim Excel dokumentom - svaka
    // sledeca izmena u istoj sesiji nastavlja da azurira TAJ isti fajl, umesto da pravi nov pri svakoj izmeni
    private Path currentWorkingExcelFile;
    private FormTemplate currentFormTemplate;
    private String currentFormPath;
    // Dokumenti prikaceni preko dugmeta "+" (levo od prompt polja) u TRENUTNOJ sesiji - njihove tabele/tekst se
    // spajaju u currentDocument, do najvise MAX_ATTACHED_DOCUMENTS. Ucitavanje JEDNOG fajla (kartica/istorija)
    // ovu listu resetuje na tacno taj fajl; "+" dodaje NOVE preko vec ucitanog.
    private final List<File> attachedDocuments = new ArrayList<>();

    private final Label documentLabel = new Label("");
    private final Label formLabel = new Label("");
    private final VBox chatBox = new VBox(18);
    private final ScrollPane chatScroll = new ScrollPane();
    private final TextArea promptField = new TextArea();

    private Stage primaryStage;
    // Podesavanja (iz modala) - zvuk se cuva kao stanje aplikacije, jezik trenutno nema realan efekat
    // (ceo model/gramatika su iskljucivo srpski) pa se bira samo "Srpski" (vidi openSettingsModal)
    private boolean soundEnabled = false;
    // Ceo tekst razgovora (obican tekst, ne UI cvorovi) - koristi se za izvoz u .txt preko gornje trake
    private final List<String> chatTranscript = new ArrayList<>();

    // Istorija ucitanih fajlova (levo od cet-a) - jedan red po JEDINSTVENOM fajlu (po apsolutnoj putanji).
    // Ponovni pristup istom fajlu ne dodaje duplikat - postojeci red se samo pomera na vrh (najsvezije prvo).
    // Cuva se na disk (HISTORY_FILE) pri svakoj izmeni i ucitava pri pokretanju - "pamti se" izmedju sesija.
    // Svaki red ima kantu za smece za rucno uklanjanje iz istorije (ne dira ucitani dokument u memoriji).
    private final VBox historyBox = new VBox(8);
    private final ScrollPane historyScroll = new ScrollPane();
    private final Map<String, HBox> historyRowsByPath = new LinkedHashMap<>();
    private final List<HistoryEntry> historyEntries = new ArrayList<>();

    private record HistoryEntry(String path, Document.DocumentType type, boolean isTemplate, long timeMillis) {}

    // Panel sa gotovim sablonima (desno od cet-a) - sadrzaj se dodaje u sledecem koraku
    private final VBox templatesBox = new VBox(8);
    private final Map<String, HBox> userTemplateRows = new LinkedHashMap<>();
    private final List<Label> assistantTexts = new ArrayList<>();
    private int assistantFontSize = MIN_FONT_SIZE;
    private final ScrollPane templatesScroll = new ScrollPane();
    private Path templatesTempDir;

    // Reference na kartice - koriste se za kratku "pulse" animaciju potvrde kad se ucita fajl
    private StackPane extractCard;
    private StackPane fillFormCard;
    // Providni slojevi preko kartica koji se glatko "utapaju" (fade) u boju koja odgovara tipu ucitanog
    // fajla - zelena za Excel, plava za Word, crvena za PDF (desna kartica nema zelenu, ne prima Excel)
    private Rectangle extractColorOverlay;
    private Rectangle fillFormColorOverlay;

    @Override
    public void start(Stage stage) {
        primaryStage = stage;
        loadSettings();
        importLegacyFeedback();
        currentModelEntry = modelArchive.latest();
        model = loadOrBootstrapModel(modelArchive.fileToLoad(currentModelEntry));
        syncWithLearningLog();
        extractor = new AIInfoExtractor(model);
        router = new PromptRouter(model);

        // Gornja i donja traka su pune boje (#121114 - ista kao logo); izmedju njih je tamniji srednji deo sa
        // panelima (kartice, istorija, cet, sabloni)
        BorderPane middle = new BorderPane();
        middle.getStyleClass().add("middle-area");
        middle.setTop(buildTopPanel());
        middle.setLeft(buildHistoryPanel());
        middle.setRight(buildTemplatesPanel());
        middle.setCenter(buildOutputPanel());

        BorderPane root = new BorderPane();
        root.setTop(buildHeader());
        root.setCenter(middle);
        root.setBottom(buildInputPanel());

        Scene scene = new Scene(root, 1260, 640);
        scene.getStylesheets().add(getClass().getResource("/ui/app.css").toExternalForm());

        stage.setTitle("AI asistent za dokumente");
        // vise velicina - Windows za naslovnu traku, traku zadataka i Alt+Tab bira najblizu, umesto da sam grubo smanjuje
        for (int size : new int[]{16, 32, 48, 64, 128, 256}) {
            stage.getIcons().add(new Image(getClass().getResourceAsStream("/ui/ikonica-" + size + ".png")));
        }
        stage.setScene(scene);
        stage.show();

        log("Dobrodošli u Papirco - asistent za dokumente.\n\n"
                + "Šta mogu:\n"
                + "  • Odgovaram na pitanja o podacima iz Excel, Word i PDF dokumenata (\"Ko je iz Beograda?\")\n"
                + "  • Popunjavam Word i PDF obrasce podacima iz baze (\"Napravi uplatnicu za Luku Jovanovića\")\n"
                + "  • Dodajem i menjam redove u Excel tabeli (\"Dodaj Petra Petrovića iz Niša\")\n"
                + "  • Spajam više tabela po imenu osobe i (Zorka 1.1) više popunjenih obrazaca u jedan Excel\n"
                + "  • (Zorka 1.2) Popunjavam obrazac iz podataka ukucanih u prompt: \"Popuni uplatnicu sa sledećim podacima: Ime Prezime, Adresa, Mesto; iznos = 300; svrha uplate = Članarina\"\n"
                + "  • (Zorka 1.3) Isto i za obrasce koje ne poznajem, i sama učim nova imena/mesta iz onoga što upišeš\n"
                + "  • (Zorka 1.4) Bolje razumem zahteve za spajanje dokumenata i agregatna pitanja (\"Prosek plata iz Beograda\", \"Koja je najveća uplata?\"), i prepoznajem mesto i kad je napisano malim slovom (\"sve iz beograda\")\n"
                + "  • (Zorka 1.5) Uređivač šablona: \"+ Novi šablon (uredi)\" u panelu Česti šabloni - napravi svoj šablon klikom, bez programiranja, i izvezi/uvezi ga kao .papirco-template fajl\n"
                + "  • (Zorka 1.6) Kažem kako sam razumeo pitanje (\"Shvatio sam: prosek kolone „Plata“ · uslovi: Grad = Beograd\"), a novu lekciju iz tvog odgovora učim samo ako ne pokvari ono što sam već tačno naučio (/provera, /nauceno, /zaboravi)\n"
                + "  • (Zorka 1.7) Gledam i parove reči, korene i završetke reči (padeže), pa bolje razumem nove formulacije i prepoznajem imena i mesta koja nikad nisam video; \"Da li je ovo bilo uspešno?\" pitam samo kad nisam siguran, a nove reči iz popunjenih polja pamtim tek kad ih vidim 3 puta\n\n"
                + "Kako se koristi: prevuci fajl na karticu (ili klikni na nju), pa piši prompt ispod.\n"
                + "Komande: kucaj / da vidiš listu (/nauci, /ocisti, /provera, /nauceno, /zaboravi).");
    }

    // Gornja traka, "lepljiva" za vrh (BorderPane.setTop ostaje fiksiran dok se cet skroluje) - logo krajnje
    // levo, dugmad za izvoz razgovora i podesavanja krajnje desno. Ispod nje idu kartice za prevlacenje fajlova.
    private HBox buildHeader() {
        // Slike se ucitavaju vec u 2x velicini prikaza (za ostre ivice na HiDPI), umesto da ImageView smanjuje veliku sliku
        ImageView icon = new ImageView(new Image(getClass().getResourceAsStream("/ui/ikonica.png"), 64, 64, true, true));
        icon.setPreserveRatio(true);
        icon.setFitHeight(32);
        icon.setSmooth(true);

        // Logo ima pozadinu #121114 - ISTU kao .root u app.css, pa se stapa sa pozadinom aplikacije (traka nema svoju boju)
        ImageView logo = new ImageView(new Image(getClass().getResourceAsStream("/ui/papirco-logo.png"), 0, 68, true, true));
        logo.setPreserveRatio(true);
        logo.setSmooth(true);
        logo.setFitHeight(34);

        HBox brandRow = new HBox(4, icon, logo);
        brandRow.setAlignment(Pos.CENTER_LEFT);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        Button exportButton = new Button("⇩ Izvezi razgovor");
        exportButton.getStyleClass().add("topbar-button");
        addHoverLift(exportButton, 1.05);
        addClickPulse(exportButton);
        exportButton.setOnAction(e -> exportChatToTxt());

        Button settingsButton = new Button("⚙ Podešavanja");
        settingsButton.getStyleClass().add("topbar-button");
        addHoverLift(settingsButton, 1.05);
        addClickPulse(settingsButton);
        settingsButton.setOnAction(e -> openSettingsModal());

        HBox topBar = new HBox(10, brandRow, spacer, exportButton, settingsButton);
        topBar.getStyleClass().add("top-bar");
        topBar.setAlignment(Pos.CENTER_LEFT);
        topBar.setPadding(new Insets(10, 20, 10, 20));
        return topBar;
    }

    // Dve odvojene kartice za prevlacenje fajlova - dashed border, dijagonalni gradijent, u stilu dizajna.
    // Leva prima Excel/Word/PDF za izvlacenje informacija (DOC/PDF/XLS) i glatko prelazi u boju tipa
    // ucitanog fajla; desna prima Word ili PDF sablon za popunjavanje (oba se sada mogu stvarno popuniti -
    // .docx preko teksta praznih polja, PDF preko pravih AcroForm formularskih polja).
    private HBox buildTopPanel() {
        extractCard = buildTypeCard("Izvuci informacije", "Prevuci Word, PDF ili Excel — ili klikni za pregled",
                documentLabel, this::loadDocumentFile, "card-fill-extract", new String[]{"DOC", "PDF", "XLS"},
                overlay -> extractColorOverlay = overlay,
                // Dok ima prikacenih fajlova, klik na karticu otvara modal sa spiskom (u njemu je i "Dodaj fajlove");
                // dok ih nema, otvara birac fajlova (moze vise odjednom)
                () -> { if (attachedDocuments.isEmpty()) chooseDocuments(); else showAttachedFilesModal(); },
                // vise prevucenih fajlova odjednom se svi prikace (jedan prevucen fajl i dalje zamenjuje sve)
                files -> { addDocumentFiles(files); return true; });
        fillFormCard = buildTypeCard("Popuni formular", "Prevuci Word ili PDF šablon — ili klikni za pregled",
                formLabel, this::loadFormFile, "card-fill-form", new String[]{"DOC", "PDF"},
                overlay -> fillFormColorOverlay = overlay, null, this::tryExportMultipleForms);

        HBox wrapper = new HBox(14, extractCard, fillFormCard);
        wrapper.setAlignment(Pos.CENTER);
        wrapper.setPadding(new Insets(16, 16, 0, 16));
        return wrapper;
    }

    // overlaySetter prima providan sloj koji ce se kasnije animirati (fade) u boju tipa ucitanog fajla - svaka
    // kartica cuva SVOJ sloj u sopstveno polje (extractColorOverlay / fillFormColorOverlay). onClickOverride,
    // ako je zadat, potpuno zamenjuje podrazumevani klik (otvaranje birača fajlova preko chooseFile).
    // multiFileHandler (nullable, samo kartica "Popuni formular") dobija priliku da obradi VISE prevucenih ili
    // izabranih fajlova odjednom (spajanje popunjenih obrazaca u Excel - vidi tryExportMultipleForms) - ako vrati
    // false (npr. aktivan model nije "Zorka 1.1"), ponasanje pada nazad na staro: ucitava se samo prvi fajl.
    private StackPane buildTypeCard(String title, String hintText, Label statusLabel, Consumer<File> onFile,
                                     String fillStyleClass, String[] fileTypes, Consumer<Rectangle> overlaySetter,
                                     Runnable onClickOverride, java.util.function.Predicate<List<File>> multiFileHandler) {
        Rectangle base = softRect(CARD_WIDTH, CARD_HEIGHT);
        base.getStyleClass().addAll("card-shape", fillStyleClass);

        StackPane panel = new StackPane(base);
        panel.getStyleClass().add("type-card");
        panel.setPrefSize(CARD_WIDTH, CARD_HEIGHT);
        panel.setMaxSize(CARD_WIDTH, CARD_HEIGHT);

        Rectangle overlay = softRect(CARD_WIDTH, CARD_HEIGHT);
        overlay.getStyleClass().add("card-shape");
        overlay.setFill(Color.TRANSPARENT);
        overlay.setOpacity(0);
        panel.getChildren().add(overlay);
        overlaySetter.accept(overlay);

        Label titleLabel = new Label(title);
        titleLabel.getStyleClass().add("zone-title");

        Label subtitle = new Label(hintText);
        subtitle.getStyleClass().add("zone-subtitle");

        HBox dots = new HBox(18);
        for (String fileType : fileTypes) {
            dots.getChildren().add(dotLegend(fileType, "dot-" + fileType.toLowerCase(Locale.ROOT)));
        }
        dots.setAlignment(Pos.CENTER);

        statusLabel.getStyleClass().add("status-label");

        VBox content = new VBox(6, titleLabel, subtitle, dots, statusLabel);
        content.setAlignment(Pos.CENTER);
        content.setPrefWidth(CARD_WIDTH - 44);
        content.setMaxWidth(CARD_WIDTH - 44);
        content.setPadding(new Insets(14));

        panel.getChildren().add(content);

        panel.setOnDragOver(event -> {
            if (event.getDragboard().hasFiles()) {
                event.acceptTransferModes(TransferMode.COPY);
            }
            event.consume();
        });
        panel.setOnDragDropped(event -> {
            List<File> files = event.getDragboard().getFiles();
            boolean success = files != null && !files.isEmpty();
            if (success) {
                if (files.size() <= 1 || multiFileHandler == null || !multiFileHandler.test(files)) {
                    onFile.accept(files.get(0));
                }
            }
            event.setDropCompleted(success);
            event.consume();
        });
        panel.setOnMouseClicked(e -> {
            if (onClickOverride != null) {
                onClickOverride.run();
            } else if (multiFileHandler != null) {
                chooseFiles(onFile, multiFileHandler);
            } else {
                chooseFile(onFile);
            }
        });
        addHoverLift(panel, 1.015);

        return panel;
    }

    // Glatak "lift" na hover (blagi skok velicine, sa lakim ubrzanjem/usporavanjem) - koristi se za kartice
    // i dugme za slanje, da interakcija deluje mekse od trenutnog CSS :hover skoka boje
    private void addHoverLift(javafx.scene.Node node, double scale) {
        ScaleTransition grow = new ScaleTransition(Duration.millis(160), node);
        grow.setToX(scale);
        grow.setToY(scale);

        ScaleTransition shrink = new ScaleTransition(Duration.millis(160), node);
        shrink.setToX(1.0);
        shrink.setToY(1.0);

        node.setOnMouseEntered(e -> {
            shrink.stop();
            grow.playFromStart();
        });
        node.setOnMouseExited(e -> {
            grow.stop();
            shrink.playFromStart();
        });
    }

    // Kratak "pritisni-pa-otpusti" skok (squish) na klik - dodatna, brza povratna informacija povrh hover
    // lifta, tako da dugme i vizuelno reaguje na sam klik, ne samo na prisustvo kursora
    private void addClickPulse(javafx.scene.Node node) {
        node.setOnMousePressed(e -> {
            ScaleTransition press = new ScaleTransition(Duration.millis(90), node);
            press.setToX(0.94);
            press.setToY(0.94);
            press.play();
        });
        node.setOnMouseReleased(e -> {
            ScaleTransition release = new ScaleTransition(Duration.millis(140), node);
            release.setToX(1.0);
            release.setToY(1.0);
            release.play();
        });
    }

    // Izvozi ceo tekstualni transkript razgovora (pamti se paralelno u chatTranscript, ne cita se iz UI
    // cvorova) kao .txt fajl na Desktop
    private void exportChatToTxt() {
        if (chatTranscript.isEmpty()) {
            log("Nema još ničega u četu za izvoz.");
            return;
        }
        try {
            Path file = new Filler().exportChatLog(String.join("\n", chatTranscript), attachedDocuments.size() == 1 ? attachedDocuments.get(0).getName().replaceFirst("(?i)\\.\\w+$", "") : "Papirco");
            log(file != null ? "Razgovor izvezen u: " + file : "Izvoz razgovora nije uspeo.");
        } catch (IOException e) {
            log("Greška pri izvozu razgovora: " + e.getMessage());
        }
    }

    // Podesavanja kao modalni popup (blokira glavni prozor dok je otvoren) - bez naslovne trake, providne
    // pozadine scene tako da se vidi samo zaobljeni, osencen panel u stilu ostatka aplikacije, sa glatkim
    // fade+scale ulaskom. Jezik trenutno realno nema efekta (ceo model/gramatika su iskljucivo srpski) - bira
    // se samo "Srpski"; pokusaj biranja "English" vraca izbor nazad uz objasnjenje u cet-u.
    private void openSettingsModal() {
        Stage modal = new Stage();
        modal.initOwner(primaryStage);
        modal.initModality(Modality.APPLICATION_MODAL);
        modal.initStyle(StageStyle.TRANSPARENT);

        Label title = new Label("Podešavanja");
        title.getStyleClass().add("settings-title");

        CheckBox soundCheck = new CheckBox("Zvuk pri odgovoru asistenta");
        soundCheck.getStyleClass().add("settings-check");
        soundCheck.setSelected(soundEnabled);
        soundCheck.selectedProperty().addListener((obs, was, isNow) -> soundEnabled = isNow);

        Label langLabel = new Label("Jezik");
        langLabel.getStyleClass().add("settings-label");

        ComboBox<String> langCombo = new ComboBox<>();
        langCombo.getItems().addAll("Srpski", "English");
        langCombo.setValue("Srpski");
        langCombo.getStyleClass().add("settings-combo");
        langCombo.setMaxWidth(Double.MAX_VALUE);
        langCombo.valueProperty().addListener((obs, oldValue, newValue) -> {
            if ("English".equals(newValue)) {
                log("Napomena: engleski jezik trenutno nije podržan - model radi isključivo sa srpskim.");
                Platform.runLater(() -> langCombo.setValue("Srpski"));
            }
        });

        // Velicina teksta poruka asistenta: od dosadasnje (najmanje) do tek malo vece; menja SAMO slova u porukama,
        // ne velicinu polja/panela - oblacici prelamaju tekst i ostaju u svom prostoru
        Label fontLabel = new Label("Veličina teksta poruka asistenta");
        fontLabel.getStyleClass().add("settings-label");
        Label small = new Label("A");
        small.setStyle("-fx-font-size: " + MIN_FONT_SIZE + "px; -fx-text-fill: rgba(255,255,255,0.6);");
        Label big = new Label("A");
        big.setStyle("-fx-font-size: " + MAX_FONT_SIZE + "px; -fx-text-fill: rgba(255,255,255,0.6);");
        Label fontValue = new Label(assistantFontSize + " px");
        fontValue.getStyleClass().add("settings-label");
        Slider fontSlider = new Slider(MIN_FONT_SIZE, MAX_FONT_SIZE, assistantFontSize);
        fontSlider.setMajorTickUnit(1);
        fontSlider.setMinorTickCount(0);
        fontSlider.setSnapToTicks(true);
        fontSlider.setBlockIncrement(1);
        fontSlider.getStyleClass().add("settings-slider");
        HBox.setHgrow(fontSlider, Priority.ALWAYS);
        fontSlider.valueProperty().addListener((obs, was, now) -> {
            int size = (int) Math.round(now.doubleValue());
            if (size != assistantFontSize) {
                assistantFontSize = size;
                fontValue.setText(size + " px");
                applyAssistantFontSize();
                saveSettings();
            }
        });
        HBox sliderRow = new HBox(10, small, fontSlider, big);
        sliderRow.setAlignment(Pos.CENTER);
        HBox fontHeader = new HBox(fontLabel);
        Region fontSpacer = new Region();
        HBox.setHgrow(fontSpacer, Priority.ALWAYS);
        fontHeader.getChildren().addAll(fontSpacer, fontValue);

        Button closeButton = new Button("Zatvori");
        closeButton.getStyleClass().add("send-button");
        addHoverLift(closeButton, 1.05);
        addClickPulse(closeButton);
        closeButton.setOnAction(e -> modal.close());
        HBox closeRow = new HBox(closeButton);
        closeRow.setAlignment(Pos.CENTER_RIGHT);

        VBox panel = new VBox(16, title, soundCheck, new VBox(6, langLabel, langCombo), new VBox(6, fontHeader, sliderRow), closeRow);
        panel.getStyleClass().add("settings-panel");
        panel.setPadding(new Insets(22));
        panel.setPrefWidth(300);
        panel.setOpacity(0);
        panel.setScaleX(0.92);
        panel.setScaleY(0.92);

        StackPane root = new StackPane(panel);
        root.setStyle("-fx-background-color: transparent;");

        Scene scene = new Scene(root, 340, 340, Color.TRANSPARENT);
        scene.getStylesheets().add(getClass().getResource("/ui/app.css").toExternalForm());
        modal.setScene(scene);

        modal.setOnShown(e -> {
            modal.setX(primaryStage.getX() + (primaryStage.getWidth() - 340) / 2);
            modal.setY(primaryStage.getY() + (primaryStage.getHeight() - 340) / 2);

            FadeTransition fade = new FadeTransition(Duration.millis(190), panel);
            fade.setToValue(1);
            ScaleTransition scale = new ScaleTransition(Duration.millis(190), panel);
            scale.setToX(1);
            scale.setToY(1);
            new ParallelTransition(panel, fade, scale).play();
        });

        modal.show();
    }

    private HBox dotLegend(String text, String dotStyleClass) {
        Circle dot = new Circle(4);
        dot.getStyleClass().add(dotStyleClass);
        Label label = new Label(text);
        label.getStyleClass().add("dot-legend");
        HBox box = new HBox(6, dot, label);
        box.setAlignment(Pos.CENTER_LEFT);
        return box;
    }

    // Pravougaonik sa mekim, dosta zaobljenim uglovima (modern soft-edge izgled)
    private Rectangle softRect(double w, double h) {
        Rectangle rect = new Rectangle(w, h);
        rect.setArcWidth(CARD_CUT);
        rect.setArcHeight(CARD_CUT);
        return rect;
    }

    // Kratka "pulse" animacija (blagi skok velicine) kao potvrda da je fajl uspesno ucitan
    private void pulseCard(StackPane card) {
        if (card == null) {
            return;
        }
        if (!Platform.isFxApplicationThread()) {
            Platform.runLater(() -> pulseCard(card));
            return;
        }
        ScaleTransition pulse = new ScaleTransition(Duration.millis(160), card);
        pulse.setFromX(1.0);
        pulse.setFromY(1.0);
        pulse.setToX(1.04);
        pulse.setToY(1.04);
        pulse.setAutoReverse(true);
        pulse.setCycleCount(2);
        pulse.play();
    }

    // Glatko (fade-out pa fade-in) prebacuje celu karticu u boju koja odgovara tipu ucitanog fajla - zelena
    // za Excel, plava za Word, crvena za PDF - kao trajna vizuelna potvrda sta je trenutno ucitano. Ako se
    // posle toga ucita fajl drugog tipa, prvo izbledi trenutna boja pa se utopi nova. Koristi se za OBE
    // kartice (svaka sa svojim overlay slojem) - leva prima i Excel, desna samo Word/PDF.
    private void animateCardColor(Rectangle overlay, Document.DocumentType type) {
        if (overlay == null || type == null) {
            return;
        }
        if (!Platform.isFxApplicationThread()) {
            Platform.runLater(() -> animateCardColor(overlay, type));
            return;
        }
        String colorHex = switch (type) {
            case xlsx, xls -> "#1b3b2c";
            case docx, doc -> "#1c2f4d";
            case pdf -> "#4a2731";
            default -> null;
        };
        if (colorHex == null) {
            return;
        }
        Color target = Color.web(colorHex);

        FadeTransition fadeOut = new FadeTransition(Duration.millis(180), overlay);
        fadeOut.setToValue(0);
        fadeOut.setOnFinished(e -> {
            overlay.setFill(target);
            FadeTransition fadeIn = new FadeTransition(Duration.millis(320), overlay);
            fadeIn.setToValue(1);
            fadeIn.play();
        });
        fadeOut.play();
    }

    private void chooseFile(Consumer<File> onFile) {
        FileChooser chooser = new FileChooser();
        File file = chooser.showOpenDialog(promptField.getScene().getWindow());
        if (file != null) {
            onFile.accept(file);
        }
    }

    // Kao chooseFile, ali dozvoljava izbor VISE fajlova odjednom (klik na "Popuni formular" kad kartica ima
    // multiFileHandler) - ako je izabran vise od jednog i handler ih prihvati (spajanje popunjenih obrazaca u
    // Excel), tu se staje; inace se ponasanje vraca na obicno ucitavanje PRVOG izabranog fajla kao sablona.
    private void chooseFiles(Consumer<File> onFile, java.util.function.Predicate<List<File>> multiFileHandler) {
        FileChooser chooser = new FileChooser();
        List<File> files = chooser.showOpenMultipleDialog(promptField.getScene().getWindow());
        if (files == null || files.isEmpty()) {
            return;
        }
        if (files.size() <= 1 || !multiFileHandler.test(files)) {
            onFile.accept(files.get(0));
        }
    }

    // Klik/prevlacenje na karticu, red istorije, meni desnog klika - citanje fajla ide na pozadinsku nit
    private void loadDocumentFile(File file) {
        runInBackground(() -> doLoadDocumentFile(file));
    }

    private void doLoadDocumentFile(File file) {
        try {
            Document.DocumentType type = docUtils.determineType(file.getName());
            Document document = new Document(file.getName(), file.getAbsolutePath(), type);
            currentDocument = new DocumentService().parse(document);
            currentDocumentType = type;
            currentDocumentFileName = file.getName();
            currentWorkingExcelFile = null;
            // Ucitavanje JEDNOG fajla (kartica ili klik na red istorije) je uvek "pocni ispocetka" - zamenjuje
            // sve dosad prikaceno, ne dodaje se na njega (za to sluzi dugme "+")
            attachedDocuments.clear();
            attachedDocuments.add(file);
            ui(() -> documentLabel.setText("Učitano: " + file.getName()));
            log("Dokument učitan: " + file.getName());
            pulseCard(extractCard);
            animateCardColor(extractColorOverlay, type);
            addHistoryEntry(file, type, false);
        } catch (Exception e) {
            log("Greška pri učitavanju dokumenta: " + e.getMessage());
        }
    }

    // Otvara birac fajlova za VISE dokumenata odjednom (klik na praznu karticu "Izvuci informacije" ili "Dodaj fajlove" u modalu) - dodaju se PREKO vec
    // ucitanog dokumenta, do najvise MAX_ATTACHED_DOCUMENTS ukupno u ovoj sesiji
    private void chooseDocuments() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(unlimitedDocuments() ? "Dodaj dokumente" : "Dodaj dokumente (do " + MAX_ATTACHED_DOCUMENTS + ")");
        List<File> files = chooser.showOpenMultipleDialog(promptField.getScene().getWindow());
        if (files != null && !files.isEmpty()) {
            addDocumentFiles(files);
        }
    }

    // Da li je aktivan model "Zorka <major>.<minor>" ili NOVIJI (npr. 1.2 nasledjuje sve iz 1.1); "Zorka snapshot 1.1" ne
    // spada ovamo - to je sacuvana kopija bez novih mogucnosti
    private boolean modelAtLeast(int major, int minor) {
        if (currentModelEntry == null) {
            return false;
        }
        java.util.regex.Matcher m = ZORKA_NAME.matcher(currentModelEntry.name().trim());
        if (!m.matches()) {
            return false;
        }
        int ma = Integer.parseInt(m.group(1));
        int mi = Integer.parseInt(m.group(2));
        return ma > major || (ma == major && mi >= minor);
    }

    private boolean unlimitedDocuments() {
        return modelAtLeast(1, 1);
    }

    private int maxAttachedDocuments() {
        return unlimitedDocuments() ? Integer.MAX_VALUE : MAX_ATTACHED_DOCUMENTS;
    }

    private String attachedCountText() {
        return unlimitedDocuments() ? String.valueOf(attachedDocuments.size())
                : attachedDocuments.size() + "/" + MAX_ATTACHED_DOCUMENTS;
    }

    private void addDocumentFiles(List<File> requested) {
        addDocumentFiles(requested, null);
    }

    // afterOnFx (moze null) se izvrsava na JavaFX niti kad su fajlovi procitani - npr. osvezavanje modala sa spiskom
    private void addDocumentFiles(List<File> requested, Runnable afterOnFx) {
        runInBackground(() -> {
            doAddDocumentFiles(requested);
            if (afterOnFx != null) {
                ui(afterOnFx);
            }
        });
    }

    private void doAddDocumentFiles(List<File> requested) {
        List<File> files = new ArrayList<>();
        for (File f : requested) {
            if (!attachedDocuments.contains(f) && !files.contains(f)) {
                files.add(f);
            }
        }
        if (files.isEmpty()) {
            log("Ti fajlovi su već prikačeni.");
            return;
        }
        int room = Math.max(0, maxAttachedDocuments() - attachedDocuments.size());
        if (room <= 0) {
            log("Već je prikačeno najviše " + maxAttachedDocuments() + " dokumenta odjednom - otvori prikačene "
                    + "fajlove (klik na karticu \"Izvuci informacije\") pa ukloni jedan pre dodavanja novog.");
            return;
        }
        List<File> toAdd = files.size() > room ? files.subList(0, room) : files;
        if (files.size() > room) {
            log("Može se dodati još samo " + room + " fajl(ova) odjednom (maksimum " + maxAttachedDocuments()
                    + ") - dodati su: " + toAdd.stream().map(File::getName).collect(Collectors.joining(", ")));
        }
        Document.DocumentType lastType = null;
        for (File file : toAdd) {
            attachedDocuments.add(file);
            lastType = docUtils.determineType(file.getName());
            addHistoryEntry(file, lastType, false);
        }
        rebuildCurrentDocumentFromAttached();
        log("Dokument(a) dodat(o): " + toAdd.stream().map(File::getName).collect(Collectors.joining(", "))
                + " (" + attachedCountText() + ")");
        pulseCard(extractCard);
        if (lastType != null) {
            animateCardColor(extractColorOverlay, lastType);
        }
    }

    // Ponovo parsira (i, ako ih ima vise, spaja preko TableJoiner) SVE trenutno prikacene fajlove od nule -
    // jednostavnije i sigurnije nego hirurski dodati/ukloniti JEDAN fajl iz vec spojene (JOIN) tabele. Koristi
    // se i posle dodavanja (addDocumentFiles) i posle uklanjanja fajla iz upotrebe (modal - vidi
    // showAttachedFilesModal/removeAttachedDocument). Uredjivanje Excel podataka kroz cet i dalje radi samo dok
    // je prikacen TACNO jedan dokument (vidi guard uz fillExcelData) - spajanje bi ucinilo koju tabelu/fajl
    // azurirati nejasnim.
    private void rebuildCurrentDocumentFromAttached() {
        if (attachedDocuments.isEmpty()) {
            clearAttachedDocuments();
            return;
        }
        try {
            List<TableData> tables = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            Document.DocumentType lastType = null;
            for (File file : attachedDocuments) {
                Document.DocumentType type = docUtils.determineType(file.getName());
                DocumentData parsed = new DocumentService().parse(new Document(file.getName(), file.getAbsolutePath(), type));
                tables.addAll(parsed.getTables());
                if (parsed.getText() != null && !parsed.getText().isBlank()) {
                    text.append(text.length() > 0 ? "\n" : "").append(parsed.getText());
                }
                lastType = type;
            }
            // Tabele koje dele dovoljno istih punih imena (ista osoba upisana u vise fajlova) se spajaju u jednu -
            // "izdvoj sve o Luki Lukicu" tako nalazi njegove podatke iz SVIH prikacenih fajlova odjednom
            currentDocument = new DocumentData(TableJoiner.withJoins(tables, model), text.toString());
            currentDocumentType = lastType;
            currentDocumentFileName = attachedDocuments.stream().map(File::getName).collect(Collectors.joining(" + "));
            currentWorkingExcelFile = null;
            String label = attachedDocuments.size() > 1 ? "Učitano: Više fajlova - klik za prikaz" : "Učitano: " + attachedDocuments.get(0).getName();
            ui(() -> documentLabel.setText(label));
        } catch (Exception e) {
            log("Greška pri učitavanju prikačenih dokumenata: " + e.getMessage());
        }
    }

    // Uklanja JEDAN fajl iz TRENUTNE upotrebe (istorija ostaje netaknuta - "x" u istoriji je odvojena radnja) i
    // ponovo sastavlja currentDocument od preostalih - poziva se iz modala (vidi showAttachedFilesModal).
    // Poziva se sa JavaFX niti kad pozadinska nit NE radi (vidi modal): spisak se menja odmah (modal ga odmah prikazuje),
    // a ponovno citanje preostalih fajlova ide na pozadinsku nit
    private void removeAttachedDocument(File file) {
        attachedDocuments.remove(file);
        log("Uklonjen iz upotrebe: " + file.getName());
        if (attachedDocuments.isEmpty()) {
            clearAttachedDocuments();
        } else {
            runInBackground(this::rebuildCurrentDocumentFromAttached);
        }
    }

    // Uklanja SVE prikacene fajlove odjednom ("Ukloni sve" u modalu) - vraca karticu "Izvuci informacije" u
    // pocetno, prazno stanje (istorija ostaje netaknuta)
    private void clearAttachedDocuments() {
        attachedDocuments.clear();
        currentDocument = null;
        currentDocumentType = null;
        currentDocumentFileName = null;
        currentWorkingExcelFile = null;
        ui(() -> documentLabel.setText(""));
        log("Svi prikačeni dokumenti su uklonjeni.");
    }

    // Modal koji prikazuje SVE trenutno prikacene dokumente - otvara se klikom na karticu "Izvuci informacije"
    // kad je bar jedan fajl vec ucitan (dok je prazna, klik i dalje otvara birac fajlova - vidi buildTopPanel).
    // "X" gore desno zatvara modal bez izmena; "x" pored svakog fajla ga uklanja SAMO iz trenutne upotrebe;
    // dugme na dnu uklanja SVE odjednom. Spisak se osvezava uzivo posle svake izmene, a modal se sam zatvara
    // kad ne ostane nijedan fajl.
    private void showAttachedFilesModal() {
        Stage modal = new Stage();
        modal.initOwner(primaryStage);
        modal.initModality(Modality.APPLICATION_MODAL);
        modal.initStyle(StageStyle.TRANSPARENT);

        Label title = new Label("Prikačeni fajlovi");
        title.getStyleClass().add("settings-title");

        Button closeButton = new Button("X");
        closeButton.getStyleClass().add("modal-close-button");
        closeButton.setOnAction(e -> modal.close());

        VBox filesList = new VBox(8);
        // desni razmak veci od sirine scrollbara (10px), da traka ne prekriva redove sa fajlovima i dugme "x"
        filesList.setPadding(new Insets(4, 16, 4, 4));
        Runnable[] refreshRef = new Runnable[1];
        refreshRef[0] = () -> {
            filesList.getChildren().clear();
            for (File file : new ArrayList<>(attachedDocuments)) {
                Label nameLabel = new Label(file.getName());
                nameLabel.getStyleClass().add("history-filename");
                nameLabel.setWrapText(true);
                HBox.setHgrow(nameLabel, Priority.ALWAYS);

                Button removeButton = new Button("x");
                removeButton.getStyleClass().add("history-delete-button");
                removeButton.setOnMouseClicked(evt -> {
                    evt.consume();
                    if (refuseWhileBusy()) {
                        return;
                    }
                    removeAttachedDocument(file);
                    if (attachedDocuments.isEmpty()) {
                        modal.close();
                    } else {
                        refreshRef[0].run();
                    }
                });

                HBox row = new HBox(8, nameLabel, removeButton);
                row.getStyleClass().add("history-item");
                row.setAlignment(Pos.CENTER_LEFT);
                filesList.getChildren().add(row);
            }
        };
        refreshRef[0].run();

        ScrollPane listScroll = new ScrollPane(filesList);
        listScroll.setFitToWidth(true);
        listScroll.setPrefHeight(Math.min(260, 56.0 * attachedDocuments.size() + 20));
        listScroll.getStyleClass().add("chat-scroll");

        Button removeAllButton = new Button("Ukloni sve");
        removeAllButton.getStyleClass().add("danger-button");
        removeAllButton.setOnAction(e -> {
            if (refuseWhileBusy()) {
                return;
            }
            clearAttachedDocuments();
            modal.close();
        });
        // "Dodaj fajlove" - jedini ulaz za DODAVANJE jos fajlova preko vec prikacenih (osim desnog klika u istoriji)
        Button addFilesButton = new Button("Dodaj fajlove");
        addFilesButton.getStyleClass().add("topbar-button");
        addFilesButton.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setTitle(unlimitedDocuments() ? "Dodaj dokumente" : "Dodaj dokumente (do " + MAX_ATTACHED_DOCUMENTS + ")");
            List<File> chosen = chooser.showOpenMultipleDialog(modal);
            if (chosen != null && !chosen.isEmpty()) {
                addDocumentFiles(chosen, () -> {
                    refreshRef[0].run();
                    listScroll.setPrefHeight(Math.min(260, 56.0 * attachedDocuments.size() + 20));
                });
            }
        });
        Region rowSpacer = new Region();
        HBox.setHgrow(rowSpacer, Priority.ALWAYS);
        HBox removeAllRow = new HBox(addFilesButton, rowSpacer, removeAllButton);
        removeAllRow.setAlignment(Pos.CENTER_LEFT);

        VBox panel = new VBox(14, title, listScroll, removeAllRow);
        panel.getStyleClass().add("settings-panel");
        panel.setPadding(new Insets(34, 22, 22, 22));
        panel.setPrefWidth(340);
        panel.setOpacity(0);
        panel.setScaleX(0.92);
        panel.setScaleY(0.92);

        StackPane root = new StackPane(panel, closeButton);
        StackPane.setAlignment(closeButton, Pos.TOP_RIGHT);
        StackPane.setMargin(closeButton, new Insets(10));
        root.setStyle("-fx-background-color: transparent;");

        Scene scene = new Scene(root, 380, 420, Color.TRANSPARENT);
        scene.getStylesheets().add(getClass().getResource("/ui/app.css").toExternalForm());
        modal.setScene(scene);

        modal.setOnShown(e -> {
            modal.setX(primaryStage.getX() + (primaryStage.getWidth() - 380) / 2);
            modal.setY(primaryStage.getY() + (primaryStage.getHeight() - 420) / 2);

            FadeTransition fade = new FadeTransition(Duration.millis(190), panel);
            fade.setToValue(1);
            ScaleTransition scale = new ScaleTransition(Duration.millis(190), panel);
            scale.setToX(1);
            scale.setToY(1);
            new ParallelTransition(panel, fade, scale).play();
        });

        modal.show();
    }

    // Ugradjeni (prazan) original svakog poznatog Word obrasca - potreban DocxFormReader-u kao osnova za
    // poredjenje pri citanju VEC POPUNJENOG primerka (vidi loadFilledFormsAndExport). Kljucevi su isti kao
    // DocxFormTemplates.knownFileNames() (malim slovima); putanje su iste kao u addTemplateEntry gore.
    private static final Map<String, String> KNOWN_DOCX_RESOURCES = Map.of(
            "zahtev-informacije-od-javnog-znacaja.docx", "/templates/Zahtev-Informacije-Od-Javnog-znacaja.docx",
            "zahtev_za_informacije_o_lokaciji.docx", "/templates/Zahtev_Za_Informacije_O_Lokaciji.docx",
            "prijava-na-javni-konkurs-2025.docx", "/templates/Prijava-na-javni-konkurs-2025.docx",
            "predlog-programa.docx", "/templates/Predlog-programa.docx",
            "prijava-javni-poziv-ucenicke-zadruge-osnovne-skole-2024.docx", "/templates/Prijava-Javni-poziv-ucenicke-zadruge-osnovne-skole-2024.docx",
            "predlog-projekta-javni-poziv-ucenicke-zadruge-osnovne-skole-2024.docx", "/templates/Predlog-projekta-Javni-poziv-ucenicke-zadruge-osnovne-skole-2024.docx"
    );

    // "Zorka 1.1" - vise POPUNJENIH primeraka istog Word obrasca odjednom (prevucenih ili izabranih na kartici
    // "Popuni formular") spaja se u JEDAN Excel, gde je svaki red jedan fajl a zaglavlja su nazivi polja obrasca
    // (vidi loadFilledFormsAndExport). Van "Zorka 1.1" ovo ostaje iskljuceno - kartica se ponasa kao pre
    // (ucitava se samo prvi fajl kao prazan sablon), da se ne bi iznenadilo postojece korisnike.
    private boolean tryExportMultipleForms(List<File> files) {
        List<File> docxFiles = files.stream()
                .filter(f -> f.getName().toLowerCase(Locale.ROOT).endsWith(".docx"))
                .toList();
        if (docxFiles.size() < 2) {
            return false;
        }
        if (!modelAtLeast(1, 1)) {
            log("Spajanje više popunjenih obrazaca u jedan Excel zahteva model \"Zorka 1.1\" ili noviji "
                    + "(izaberi ga u meniju modela dole levo) - učitan je samo prvi fajl.");
            return false;
        }
        // true i kad je nit zauzeta (poruka je vec ispisana) - inace bi se umesto toga pokusalo ucitavanje prvog fajla
        runInBackground(() -> loadFilledFormsAndExport(docxFiles));
        return true;
    }

    // Cita svaki fajl kao VEC POPUNJEN primerak nekog poznatog Word obrasca (form.DocxFormReader - poredi sa
    // ugradjenim praznim originalom da bi izvukao upisane vrednosti), pa sve redove spaja u jedan .xlsx (Filler.
    // exportExcel) sa zaglavljima = nazivi polja obrasca. Svi fajlovi moraju biti ISTI obrazac - fajl koji nije
    // prepoznat ili je drugaciji obrazac od ostalih se preskace (uz poruku), ne prekida ceo posao.
    private void loadFilledFormsAndExport(List<File> files) {
        try {
            String templateKey = null;
            form.DocxFormTemplates.Definition def = null;
            List<Map<String, String>> rows = new ArrayList<>();

            for (File f : files) {
                try (InputStream in = Files.newInputStream(f.toPath());
                     org.apache.poi.xwpf.usermodel.XWPFDocument filledDoc = new org.apache.poi.xwpf.usermodel.XWPFDocument(in)) {
                    String key = form.DocxFormReader.detectTemplate(filledDoc);
                    if (key == null) {
                        log("Obrazac nije prepoznat: " + f.getName() + " (preskočen).");
                        continue;
                    }
                    if (templateKey == null) {
                        templateKey = key;
                        def = form.DocxFormTemplates.forFile(key);
                    } else if (!templateKey.equals(key)) {
                        log("Fajl " + f.getName() + " je drugačiji obrazac (" + key + ") od ostalih (" + templateKey + ") - preskočen.");
                        continue;
                    }
                    String resourcePath = KNOWN_DOCX_RESOURCES.get(key);
                    if (resourcePath == null) {
                        log("Nema ugrađenog originala za obrazac: " + key + " - preskočen.");
                        continue;
                    }
                    try (InputStream origIn = getClass().getResourceAsStream(resourcePath)) {
                        if (origIn == null) {
                            log("Originalni šablon nije pronađen u aplikaciji: " + resourcePath);
                            continue;
                        }
                        org.apache.poi.xwpf.usermodel.XWPFDocument original = new org.apache.poi.xwpf.usermodel.XWPFDocument(origIn);
                        rows.add(form.DocxFormReader.read(original, filledDoc, def.fields()));
                        original.close();
                    }
                } catch (IOException ex) {
                    log("Greška pri čitanju " + f.getName() + ": " + ex.getMessage());
                }
            }

            if (def == null || rows.isEmpty()) {
                log("Nijedan fajl nije mogao da se pročita kao poznat, popunjen obrazac.");
                return;
            }

            List<String> headers = def.labels();
            List<List<String>> table = new ArrayList<>();
            for (Map<String, String> row : rows) {
                List<String> line = new ArrayList<>();
                for (String h : headers) {
                    line.add(row.getOrDefault(h, ""));
                }
                table.add(line);
            }
            Path out = new Filler().exportExcel(headers, table, formTemplateTitle(templateKey), "spojeno");
            if (out != null) {
                log("Spojeno " + rows.size() + " popunjenih obrazaca (" + templateKey + ") u " + out.getFileName() + " (Desktop).");
            } else {
                log("Nije bilo šta da se izveze.");
            }
        } catch (Exception ex) {
            log("Greška pri spajanju obrazaca: " + ex.getMessage());
        }
    }

    // Za PDF sablon prvo pokusava da procita PRAVA (AcroForm) formularska polja - ako ih ima, TO su polja
    // koja ce se popunjavati (preko Filler.fillPdfFormForAll); ako PDF nema takva polja (skeniran/ravan PDF),
    // pada na staru detekciju praznina po tekstu (___), isto kao za .docx.
    private void loadFormFile(File file) {
        loadFormFile(file, true);
    }

    // Sa JavaFX niti (kartica, istorija, red sopstvenog sablona) - citanje ide na pozadinsku nit
    private void loadFormFile(File file, boolean recordInHistory) {
        runInBackground(() -> doLoadFormFile(file, recordInHistory));
    }

    // recordInHistory=false koristi ugradjeni sabloni iz desnog panela - oni imaju svoje mesto, pa se ne
    // upisuju u istoriju ucitanih fajlova (koja je samo za fajlove koje je korisnik sam uneo)
    private void doLoadFormFile(File file, boolean recordInHistory) {
        try {
            Document.DocumentType type = docUtils.determineType(file.getName());
            Document document = new Document(file.getName(), file.getAbsolutePath(), type);
            DocumentData data = new DocumentService().parse(document);

            if (type == Document.DocumentType.pdf) {
                // Poznati sablon (npr. Nalog za uplatu), ili korisnicki napravljen u Uredjivacu sablona
                // (RuntimeTemplateRegistry, vidi loadCustomTemplate) -> citljive labele umesto besmislenih imena polja
                List<String> knownLabels = new ArrayList<>(PdfTemplateFields.forFile(file.getName()).keySet());
                if (knownLabels.isEmpty()) {
                    knownLabels = new ArrayList<>(RuntimeTemplateRegistry.pdfFieldsFor(file.getName()).keySet());
                }
                List<String> pdfFields = knownLabels.isEmpty()
                        ? new Filler().readPdfFormFields(file.getAbsolutePath())
                        : knownLabels;
                currentFormTemplate = pdfFields.isEmpty()
                        ? FormTemplate.detectBlanks(file.getName(), data.getText())
                        : new FormTemplate(file.getName(), pdfFields);
            } else if (DocxFormTemplates.has(file.getName())) {
                // Poznat Word obrazac (prazne celije tabele, redovi ispod naslova...) - polja i kolone baze su definisani
                currentFormTemplate = new FormTemplate(file.getName(), new ArrayList<>(DocxFormTemplates.labelsFor(file.getName())));
            } else if (RuntimeTemplateRegistry.docxFor(file.getName()) != null) {
                // Korisnicki napravljen Word obrazac (vidi loadCustomTemplate) - ista ideja, samo ucitano iz
                // custom-templates/ u ovoj sesiji umesto iz ugradjenog koda
                currentFormTemplate = new FormTemplate(file.getName(),
                        new ArrayList<>(RuntimeTemplateRegistry.docxFor(file.getName()).labels()));
            } else {
                currentFormTemplate = FormTemplate.detectBlanks(file.getName(), data.getText());
            }

            Map<String, String> specs = PdfTemplateFields.specsFor(file.getName());
            if (specs.isEmpty()) {
                specs = DocxFormTemplates.specsFor(file.getName());
            }
            if (specs.isEmpty()) {
                specs = RuntimeTemplateRegistry.specsFor(file.getName());
            }
            currentFormTemplate.setValueSpecs(specs);
            currentFormTemplate.setFieldAliases(PdfTemplateFields.fieldAliasesFor(file.getName()));
            currentFormTemplate.setLookupLabels(PdfTemplateFields.lookupLabelsFor(file.getName()));
            List<String> nicknames = PdfTemplateFields.aliasesFor(file.getName());
            if (nicknames.isEmpty()) {
                nicknames = RuntimeTemplateRegistry.nicknamesFor(file.getName());
            }
            currentFormTemplate.setNicknames(nicknames);
            // Zorka 1.3: obrazac koji nije medju poznatim (nema unapred pripremljen spisak naziva polja) svejedno
            // dobija nazive polja "sam od sebe" - svako prazno polje otkriveno u tekstu ("___") postaje SVOJ
            // sopstveni naziv, sto omogucava popunjavanje iz ukucanih vrednosti ("polje = vrednost", vidi
            // agent.PromptFormData) i za obrasce koje aplikacija nikad ranije nije videla
            if (modelAtLeast(1, 3) && currentFormTemplate.getFieldAliases().isEmpty() && !currentFormTemplate.getFields().isEmpty()) {
                Map<String, List<String>> autoAliases = new LinkedHashMap<>();
                for (String field : currentFormTemplate.getFields()) {
                    autoAliases.put(field, List.of(field));
                }
                currentFormTemplate.setFieldAliases(autoAliases);
                if (currentFormTemplate.getLookupLabels().isEmpty()) {
                    // Koje od otkrivenih polja je "identitet" (za uvodni deo bez naziva polja) se pogadja po
                    // recima u samoj labeli ("ime", "kandidat", "podnosilac"...) - prvo polje u dokumentu cesto
                    // NIJE ime osobe (npr. "Naziv ustanove..." moze doci pre "Ime i prezime kandidata")
                    String identity = PromptFormData.guessIdentityField(currentFormTemplate.getFields());
                    if (identity != null) {
                        currentFormTemplate.setLookupLabels(java.util.Set.of(identity));
                    }
                }
            }
            currentFormPath = file.getAbsolutePath();
            ui(() -> formLabel.setText("Učitano: " + file.getName()));
            List<String> shownFields = currentFormTemplate.getFields();
            log("Šablon učitan: " + file.getName() + "\n\nPrazna polja (" + shownFields.size() + "):\n" + bulletList(shownFields, 30));
            if (!isFillableForm(file.getName())) {
                log("Napomena: šabloni tipa ." + type.name() + " se mogu samo učitati i pregledati - popunjavanje je podržano "
                        + "za .docx i .pdf. Otvori ga u Wordu/Excelu i sačuvaj kao .docx (ili .pdf sa poljima) pa ga učitaj ponovo.");
            }
            pulseCard(fillFormCard);
            animateCardColor(fillFormColorOverlay, type);
            if (recordInHistory) {
                addHistoryEntry(file, type, true);
            }
        } catch (Exception e) {
            log("Greška pri učitavanju sablona: " + e.getMessage());
        }
    }

    // Istorija ucitanih fajlova, levo od cet-a - ponovo koristi TACNO iste stilske klase kao cet panel
    // ("chat-scroll"/"chat-box") da bi izgledala potpuno isto (pozadina, ivica, senka, scrollbar), samo je
    // uza i ima svoj sadrzaj
    private ScrollPane buildHistoryPanel() {
        Label title = new Label("ISTORIJA FAJLOVA");
        title.getStyleClass().add("history-title");

        Label empty = new Label("Ovde će se pojaviti\nučitani fajlovi.");
        empty.getStyleClass().add("history-empty");
        empty.setWrapText(true);

        Button clearHistoryButton = new Button("Obriši sve");
        clearHistoryButton.getStyleClass().addAll("panel-action", "panel-action-danger");
        clearHistoryButton.setOnAction(e -> clearHistory());
        historyBox.getChildren().addAll(new VBox(2, title, clearHistoryButton), empty);
        historyBox.setPadding(new Insets(16, 26, 16, 16));
        historyBox.getStyleClass().add("chat-box");

        historyScroll.setContent(historyBox);
        historyScroll.setFitToWidth(true);
        historyScroll.getStyleClass().add("chat-scroll");
        historyScroll.setPrefWidth(190);
        historyScroll.setMinWidth(190);
        historyScroll.setMaxWidth(190);
        BorderPane.setMargin(historyScroll, new Insets(16, 0, 16, 16));
        loadHistoryFromDisk();
        return historyScroll;
    }

    // Panel sa gotovim PDF/DOCX sablonima, desno od cet-a - ista sirina, stil i marginske proporcije kao
    // istorija fajlova (ogledalo sa desne strane). Za sada prazan sa placeholderom; sabloni se dodaju kasnije.
    private ScrollPane buildTemplatesPanel() {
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
        if (modelAtLeast(1, 5)) {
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
        if (modelAtLeast(1, 5)) {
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
        dot.getStyleClass().add(dotStyleClassFor(type));

        Label nameLabel = new Label(displayName);
        nameLabel.getStyleClass().add("history-filename");
        nameLabel.setWrapText(true);

        Label metaLabel = new Label(type.name().toUpperCase(Locale.ROOT) + " • Šablon");
        metaLabel.getStyleClass().add("history-meta");

        HBox row = new HBox(8, dot, new VBox(2, nameLabel, metaLabel));
        row.getStyleClass().add("history-item");
        row.setAlignment(Pos.TOP_LEFT);
        row.setOnMouseClicked(e -> loadBundledTemplate(resourcePath));
        addHoverLift(row, 1.02);

        templatesBox.getChildren().add(row);
        animateBubbleIn(row);
    }

    // "+ Dodaj sablon" - korisnik bira sopstvene sablone (Word, PDF, Excel) sa diska; ostaju u panelu izmedju
    // pokretanja (USER_TEMPLATES_FILE) i mogu se ukloniti "x" na svom redu. Klik na red ucitava sablon u karticu
    // "Popuni formular", isto kao za ugradjene.
    private void chooseUserTemplates() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Dodaj šablone");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Šabloni (Word, PDF, Excel)", "*.docx", "*.doc", "*.pdf", "*.xlsx", "*.xls"));
        List<File> files = chooser.showOpenMultipleDialog(promptField.getScene().getWindow());
        if (files == null || files.isEmpty()) {
            return;
        }
        for (File file : files) {
            if (!userTemplateRows.containsKey(file.getAbsolutePath())) {
                addUserTemplateEntry(file);
            }
        }
        persistUserTemplates();
        log("Dodato šablona: " + files.size());
    }

    private void addUserTemplateEntry(File file) {
        if (templatesBox.getChildren().size() >= 2 && templatesBox.getChildren().get(1).getStyleClass().contains("history-empty")) {
            templatesBox.getChildren().remove(1);
        }
        String key = file.getAbsolutePath();
        Document.DocumentType type = docUtils.determineType(file.getName());

        Circle dot = new Circle(4);
        dot.getStyleClass().add(dotStyleClassFor(type));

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
                loadFormFile(file, false);
            } else {
                log("Šablon više ne postoji na disku: " + file.getAbsolutePath());
            }
        });
        attachFileContextMenu(row, file, () -> {
            HBox r = userTemplateRows.remove(key);
            if (r != null) {
                templatesBox.getChildren().remove(r);
                persistUserTemplates();
            }
        });
        addHoverLift(row, 1.02);

        templatesBox.getChildren().add(row);
        userTemplateRows.put(key, row);
        animateBubbleIn(row);
    }

    private void persistUserTemplates() {
        try {
            Files.write(USER_TEMPLATES_FILE, new ArrayList<>(userTemplateRows.keySet()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log("Upozorenje: lista sopstvenih šablona nije sačuvana (" + e.getMessage() + ")");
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

    // Loader radi sa fajlom na disku, pa se ugradjeni sablon (resurs) prvo izvuce u privremeni folder
    // (jednom po sesiji) - tek onda ide istim putem kao svaki drugi sablon (loadFormFile).
    private void loadBundledTemplate(String resourcePath) {
        runInBackground(() -> doLoadBundledTemplate(resourcePath));
    }

    private void doLoadBundledTemplate(String resourcePath) {
        try {
            if (templatesTempDir == null) {
                templatesTempDir = Files.createTempDirectory("papirco-sabloni");
                templatesTempDir.toFile().deleteOnExit();
            }
            Path target = templatesTempDir.resolve(Path.of(resourcePath).getFileName().toString());
            if (!Files.exists(target)) {
                try (InputStream in = getClass().getResourceAsStream(resourcePath)) {
                    if (in == null) {
                        log("Šablon nije pronađen u aplikaciji: " + resourcePath);
                        return;
                    }
                    Files.copy(in, target);
                }
                target.toFile().deleteOnExit();
            }
            doLoadFormFile(target.toFile(), false);
        } catch (IOException e) {
            log("Greška pri otvaranju šablona: " + e.getMessage());
        }
    }

    // Zorka 1.5: otvara Uredjivac sablona (TemplateEditorWindow) - novi sablon koji tamo nastane se odmah
    // pojavljuje u ovom panelu (reloadCustomTemplatesPanel), bez ponovnog pokretanja aplikacije
    private void openTemplateEditor() {
        new TemplateEditorWindow(primaryStage, this::reloadCustomTemplatesPanel).show();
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
        CustomTemplateCodec.CustomTemplate meta = peekCustomTemplateMetadata(entry);
        Document.DocumentType type = meta != null && meta.sourceKind() == CustomTemplateCodec.SourceKind.PDF
                ? Document.DocumentType.pdf : Document.DocumentType.docx;

        Circle dot = new Circle(4);
        dot.getStyleClass().add(dotStyleClassFor(type));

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
                loadCustomTemplate(entry);
            }
        });
        addHoverLift(row, 1.02);

        templatesBox.getChildren().add(row);
        animateBubbleIn(row);
    }

    // Kopira registrovani .papirco-template fajl na mesto koje korisnik izabere (podrazumevano Desktop, isti
    // naziv kao Filler koristi za ostale izvoze) - fajl se moze poslati drugoj osobi ili drugoj instalaciji
    // aplikacije, koja ga ucitava preko "Uvezi šablon..." (importCustomTemplate)
    private void exportCustomTemplate(TemplateArchive.TemplateEntry entry) {
        TemplateArchive archive = new TemplateArchive();
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Izvezi šablon");
        chooser.setInitialDirectory(new Filler().resolveDesktop().toFile());
        chooser.setInitialFileName(entry.name() + " - šablon.papirco-template");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Papirco šablon", "*.papirco-template"));
        File target = chooser.showSaveDialog(promptField.getScene().getWindow());
        if (target == null) {
            return;
        }
        try {
            Files.copy(archive.fileFor(entry), target.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            log("Šablon izvezen u: " + target.getAbsolutePath());
        } catch (IOException e) {
            log("Greška pri izvozu šablona: " + e.getMessage());
        }
    }

    // Ucitava .papirco-template fajl koji je NEKO DRUGI napravio (ili koji je ovaj korisnik ranije izvezao) -
    // registruje ga pod njegovim sopstvenim nazivom (iz template.properties) i odmah ga dodaje u panel
    private void importCustomTemplate() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle("Uvezi šablon");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("Papirco šablon", "*.papirco-template"));
        File picked = chooser.showOpenDialog(promptField.getScene().getWindow());
        if (picked == null) {
            return;
        }
        try {
            CustomTemplateCodec.CustomTemplate template = peekCustomTemplateMetadataFromFile(picked.toPath());
            if (template == null) {
                log("Fajl nije važeći .papirco-template: " + picked.getName());
                return;
            }
            TemplateArchive archive = new TemplateArchive();
            TemplateArchive.TemplateEntry entry = archive.register(template.displayName(),
                    TemplateArchive.fileNameFor(template.displayName() + "-" + System.currentTimeMillis()));
            Files.copy(picked.toPath(), archive.fileFor(entry), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            addCustomTemplateEntry(entry);
            log("Šablon uvezen: " + entry.name());
        } catch (IOException e) {
            log("Greška pri uvozu šablona: " + e.getMessage());
        }
    }

    private CustomTemplateCodec.CustomTemplate peekCustomTemplateMetadataFromFile(Path papircoTemplateFile) {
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
    private CustomTemplateCodec.CustomTemplate peekCustomTemplateMetadata(TemplateArchive.TemplateEntry entry) {
        return peekCustomTemplateMetadataFromFile(new TemplateArchive().fileFor(entry));
    }

    // Da li prompt pominje naziv/nadimak NEKOG registrovanog korisnickog sablona - isto kao bundledFormMentioned,
    // ali za sablone napravljene u Uredjivacu sablona (vidi TemplateArchive)
    private TemplateArchive.TemplateEntry customTemplateMentioned(String input) {
        for (TemplateArchive.TemplateEntry entry : new TemplateArchive().list()) {
            CustomTemplateCodec.CustomTemplate meta = peekCustomTemplateMetadata(entry);
            if (meta == null) {
                continue;
            }
            List<String> terms = new ArrayList<>(meta.nicknames());
            terms.add(meta.displayName());
            for (String term : terms) {
                if (term != null && !term.isBlank() && model.mentionsTerm(input, term)) {
                    return entry;
                }
            }
        }
        return null;
    }

    // Ekstrahuje prazan izvorni dokument korisnickog sablona u templatesTempDir, registruje njegova polja u
    // RuntimeTemplateRegistry (da i Filler i loadFormFile mogu da ih prepoznaju po nazivu tog fajla - vidi
    // RuntimeTemplateRegistry), i ucitava ga kao da je upravo prevucen. Jedinstven naziv fajla po registrovanom
    // sablonu (ne samo "source.docx") spречava da se razliciti custom sabloni pomesaju u registru/temp folderu.
    private void loadCustomTemplate(TemplateArchive.TemplateEntry entry) {
        runInBackground(() -> doLoadCustomTemplate(entry));
    }

    private void doLoadCustomTemplate(TemplateArchive.TemplateEntry entry) {
        try {
            if (templatesTempDir == null) {
                templatesTempDir = Files.createTempDirectory("papirco-sabloni");
                templatesTempDir.toFile().deleteOnExit();
            }
            TemplateArchive archive = new TemplateArchive();
            CustomTemplatePackage.Loaded loaded = CustomTemplatePackage.read(archive.fileFor(entry), templatesTempDir);
            CustomTemplateCodec.CustomTemplate template = loaded.template();
            boolean isPdf = template.sourceKind() == CustomTemplateCodec.SourceKind.PDF;
            String uniqueFileName = TemplateArchive.fileNameFor(entry.name()).replace(".papirco-template", "")
                    + (isPdf ? ".pdf" : ".docx");
            Path renamed = templatesTempDir.resolve(uniqueFileName);
            Files.copy(loaded.extractedSource(), renamed, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            renamed.toFile().deleteOnExit();

            if (isPdf) {
                Map<String, String> labelToField = new LinkedHashMap<>();
                Map<String, String> specs = new LinkedHashMap<>();
                for (CustomTemplateCodec.PdfField f : template.pdfFields()) {
                    labelToField.put(f.label(), f.acroFieldName());
                    if (f.spec() != null) {
                        specs.put(f.label(), f.spec());
                    }
                }
                RuntimeTemplateRegistry.registerPdf(uniqueFileName, labelToField, specs, template.nicknames());
            } else {
                RuntimeTemplateRegistry.registerDocx(uniqueFileName, template.docxDefinition(), template.nicknames());
            }

            doLoadFormFile(renamed.toFile(), false);
            if (template.identityField() != null && currentFormTemplate != null && currentFormTemplate.getLookupLabels().isEmpty()) {
                currentFormTemplate.setLookupLabels(java.util.Set.of(template.identityField()));
            }
        } catch (IOException e) {
            log("Greška pri otvaranju šablona: " + e.getMessage());
        }
    }

    // Dodaje/pomera jedan red u istoriju fajlova (obojena tacka po tipu + ime fajla + vrsta/vreme), sa istom
    // fade+slide animacijom ulaska kao cet poruke. Prvi poziv uklanja placeholder poruku "Ovde će se...".
    // Red je KLIKABILAN - ponovo ucitava TACNO taj fajl u odgovarajucu karticu (isTemplate bira izmedju
    // "Popuni formular" i "Izvuci informacije"), tako da istorija sluzi i kao brz pristup ranije koriscenim
    // fajlovima, ne samo kao log. Fajl se prepoznaje po APSOLUTNOJ PUTANJI - ponovni pristup istom fajlu ne
    // pravi duplikat, nego samo POMERA postojeci red na vrh (najsvezije prvo), sa osvezenim vremenom.
    private void addHistoryEntry(File file, Document.DocumentType type, boolean isTemplate) {
        long now = System.currentTimeMillis();
        ui(() -> {
            insertHistoryRow(file, type, isTemplate, now);
            persistHistory();
        });
    }

    // Gradi/pomera red u UI i beleži ga u historyEntries, BEZ upisa na disk - koristi se i pri obnavljanju
    // sacuvane istorije pri pokretanju (gde se originalno vreme cuva nepromenjeno, umesto da se stavi "sada")
    private void insertHistoryRow(File file, Document.DocumentType type, boolean isTemplate, long timeMillis) {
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
        Consumer<File> reloadAction = isTemplate ? this::loadFormFile : this::loadDocumentFile;

        Circle dot = new Circle(4);
        dot.getStyleClass().add(dotStyleClassFor(type));

        Label nameLabel = new Label(file.getName());
        nameLabel.getStyleClass().add("history-filename");
        nameLabel.setWrapText(true);

        Label metaLabel = new Label(kindLabel + " • " + formatHistoryTime(timeMillis));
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
            removeHistoryEntry(key);
        });

        HBox row = new HBox(6, dot, textColumn, deleteButton);
        row.getStyleClass().add("history-item");
        row.setAlignment(Pos.CENTER_LEFT);
        row.setOnMouseClicked(e -> {
            if (e.getButton() == MouseButton.PRIMARY) {
                reloadAction.accept(file);
            }
        });
        attachFileContextMenu(row, file, () -> removeHistoryEntry(key));
        addHoverLift(row, 1.02);

        // Indeks 1 = odmah posle naslova "ISTORIJA FAJLOVA" - najsvezije UVEK na vrhu liste
        historyBox.getChildren().add(1, row);
        historyRowsByPath.put(key, row);
        historyEntries.add(0, new HistoryEntry(key, type, isTemplate, timeMillis));
        animateBubbleIn(row);
        Platform.runLater(() -> historyScroll.setVvalue(0.0));
    }

    // "Obrisi sve" u zaglavlju istorije - trazi POTVRDU (nepovratno), pa prazni celu listu i sacuvani fajl.
    // Ucitani dokumenti/sabloni u memoriji ostaju netaknuti (kao i kod uklanjanja jednog reda).
    private void clearHistory() {
        if (historyEntries.isEmpty()) {
            return;
        }
        Alert confirm = new Alert(AlertType.CONFIRMATION);
        confirm.setTitle("Brisanje istorije");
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
        Label empty = new Label("Ovde će se pojaviti\nučitani fajlovi.");
        empty.getStyleClass().add("history-empty");
        empty.setWrapText(true);
        historyBox.getChildren().add(1, empty);
        persistHistory();
        log("Istorija fajlova je obrisana.");
    }

    // Meni na desni klik na fajl (red istorije ili sopstveni sablon): Otvori | Dodaj u "Izvuci informacije"
    // pojedinacno (zamenjuje sve prikaceno) / zajedno (dodaje uz vec prikacene) | Izbaci (iz liste - fajl na disku
    // se ne brise).
    private void attachFileContextMenu(HBox row, File file, Runnable onRemove) {
        MenuItem open = new MenuItem("Otvori");
        open.setOnAction(e -> openFileExternally(file));

        MenuItem single = new MenuItem("Dodaj u \"Izvuci informacije\" pojedinačno");
        single.setOnAction(e -> {
            if (!file.isFile()) {
                log("Fajl više ne postoji na disku: " + file.getAbsolutePath());
                return;
            }
            loadDocumentFile(file);
        });

        MenuItem together = new MenuItem("Dodaj u \"Izvuci informacije\" zajedno");
        together.setOnAction(e -> {
            if (!file.isFile()) {
                log("Fajl više ne postoji na disku: " + file.getAbsolutePath());
                return;
            }
            addDocumentFiles(List.of(file));
        });

        MenuItem remove = new MenuItem("Izbaci");
        remove.setOnAction(e -> onRemove.run());

        ContextMenu menu = new ContextMenu(open, new SeparatorMenuItem(), single, together, new SeparatorMenuItem(), remove);
        row.getProperties().put("contextMenu", menu);
        row.setOnContextMenuRequested(e -> {
            menu.show(row, e.getScreenX(), e.getScreenY());
            e.consume();
        });
    }

    // Otvara fajl u podrazumevanoj aplikaciji operativnog sistema (Word, Excel, PDF citac...)
    private void openFileExternally(File file) {
        if (!file.isFile()) {
            log("Fajl više ne postoji na disku: " + file.getAbsolutePath());
            return;
        }
        Thread opener = new Thread(() -> {
            try {
                java.awt.Desktop.getDesktop().open(file);
            } catch (Exception ex) {
                Platform.runLater(() -> log("Fajl nije mogao da se otvori: " + ex.getMessage()));
            }
        }, "open-file");
        opener.setDaemon(true);
        opener.start();
    }

    // Uklanja jedan red iz istorije (klik na kantu za smece) - samo iz liste za brz pristup, ucitani
    // dokument/sablon u memoriji se ne dira. Izmena se odmah upisuje na disk.
    private void removeHistoryEntry(String path) {
        HBox row = historyRowsByPath.remove(path);
        if (row == null) {
            return;
        }
        historyBox.getChildren().remove(row);
        historyEntries.removeIf(entry -> entry.path().equals(path));
        if (historyEntries.isEmpty()) {
            Label empty = new Label("Ovde će se pojaviti\nučitani fajlovi.");
            empty.getStyleClass().add("history-empty");
            empty.setWrapText(true);
            historyBox.getChildren().add(1, empty);
        }
        persistHistory();
    }

    // Cuva istoriju na disk (putanja\ttip\tisTemplate\tvreme po redu, najnovije prvo) - greska pri pisanju se
    // samo zabelezi u cet, ne prekida rad aplikacije
    private void persistHistory() {
        List<String> lines = new ArrayList<>();
        for (HistoryEntry entry : historyEntries) {
            lines.add(entry.path() + "\t" + entry.type().name() + "\t" + entry.isTemplate() + "\t" + entry.timeMillis());
        }
        try {
            Files.write(HISTORY_FILE, lines, StandardCharsets.UTF_8);
        } catch (IOException e) {
            log("Upozorenje: istorija fajlova nije sačuvana (" + e.getMessage() + ")");
        }
    }

    // Ucitava sacuvanu istoriju sa prethodnog pokretanja - tako istorija "pamti sebe" izmedju sesija. Redovi
    // ciji fajl vise ne postoji na disku (premesten/obrisan u medjuvremenu) se tiho preskacu i izbace iz
    // sacuvane liste pri sledecem pisanju.
    private void loadHistoryFromDisk() {
        if (!Files.exists(HISTORY_FILE)) {
            return;
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(HISTORY_FILE, StandardCharsets.UTF_8);
        } catch (IOException e) {
            return;
        }
        boolean skippedAny = false;
        // Fajl je zapisan najnovije-prvo; ucitava se OBRNUTIM redosledom da insertHistoryRow (koji uvek dodaje
        // na vrh) rekonstruise TACNO isti redosled
        for (int i = lines.size() - 1; i >= 0; i--) {
            String[] parts = lines.get(i).split("\t", 4);
            if (parts.length != 4) {
                skippedAny = true;
                continue;
            }
            File file = new File(parts[0]);
            if (!file.isFile()) {
                skippedAny = true;
                continue;
            }
            try {
                Document.DocumentType type = Document.DocumentType.valueOf(parts[1]);
                boolean isTemplate = Boolean.parseBoolean(parts[2]);
                long timeMillis = Long.parseLong(parts[3]);
                insertHistoryRow(file, type, isTemplate, timeMillis);
            } catch (Exception e) {
                skippedAny = true;
            }
        }
        if (skippedAny) {
            persistHistory();
        }
    }

    private String formatHistoryTime(long timeMillis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(timeMillis), ZoneId.systemDefault())
                .toLocalTime().format(TIME_FORMAT);
    }

    private String dotStyleClassFor(Document.DocumentType type) {
        return switch (type) {
            case xlsx, xls -> "dot-xls";
            case pdf -> "dot-pdf";
            default -> "dot-doc";
        };
    }

    private ScrollPane buildOutputPanel() {
        chatBox.setPadding(new Insets(16, 26, 16, 16));
        chatBox.getStyleClass().add("chat-box");

        chatScroll.setContent(chatBox);
        chatScroll.setFitToWidth(true);
        chatScroll.getStyleClass().add("chat-scroll");
        BorderPane.setMargin(chatScroll, new Insets(16));
        return chatScroll;
    }

    // Jedan "oblacic" u cetu - poravnat desno za korisnika (bez imena), levo sa imenom/avatarom za AI
    private void addBubble(String text, boolean isUser) {
        String time = LocalTime.now().format(TIME_FORMAT);
        chatTranscript.add("[" + time + "] " + (isUser ? "Vi" : ASSISTANT_NAME) + ": " + text);
        if (!isUser && soundEnabled) {
            java.awt.Toolkit.getDefaultToolkit().beep();
        }

        Label bubble = new Label(text);
        bubble.setWrapText(true);
        bubble.setMaxWidth(480);
        bubble.getStyleClass().addAll("chat-bubble", isUser ? "chat-bubble-user" : "chat-bubble-ai");
        if (!isUser) {
            registerAssistantText(bubble);
        }

        Label timeLabel = new Label(time);
        timeLabel.getStyleClass().add("chat-time");

        VBox column = new VBox(6);
        column.setMaxWidth(480);

        HBox row;
        if (isUser) {
            HBox header = new HBox(timeLabel);
            header.setAlignment(Pos.CENTER_RIGHT);
            column.setAlignment(Pos.CENTER_RIGHT);
            column.getChildren().addAll(header, bubble);

            row = new HBox(column);
            row.setMaxWidth(Double.MAX_VALUE);
            row.setAlignment(Pos.CENTER_RIGHT);
        } else {
            row = assistantRow(bubble, timeLabel);
        }

        chatBox.getChildren().add(row);
        animateBubbleIn(row);
        scrollChatToBottom();
    }

    // Red asistenta u cetu: avatar + ime/vreme iznad + "oblacic" (obican tekst ili kartica sa dugmadima)
    private HBox assistantRow(Region bubble, Label timeLabel) {
        Label nameLabel = new Label(ASSISTANT_NAME);
        nameLabel.getStyleClass().add("chat-name");

        HBox header = new HBox(8, nameLabel, timeLabel);
        header.setAlignment(Pos.CENTER_LEFT);

        VBox column = new VBox(6, header, bubble);
        column.setMaxWidth(480);
        column.setAlignment(Pos.CENTER_LEFT);

        HBox row = new HBox(10, buildAvatar(), column);
        row.setMaxWidth(Double.MAX_VALUE);
        row.setAlignment(Pos.CENTER_LEFT);
        return row;
    }

    // ---- Velicina teksta poruka asistenta (Podesavanja) ------------------------------------------------------------
    // Menja se SAMO velicina slova unutar poruka asistenta - oblacici se prilagode tekstu (prelom reda), a velicine
    // panela, kartica i cet oblasti se ne diraju.
    private void registerAssistantText(Label label) {
        assistantTexts.add(label);
        label.setStyle("-fx-font-size: " + assistantFontSize + "px;");
    }

    private void applyAssistantFontSize() {
        for (Label l : assistantTexts) {
            l.setStyle("-fx-font-size: " + assistantFontSize + "px;");
        }
    }

    private void loadSettings() {
        try {
            if (Files.exists(SETTINGS_FILE)) {
                for (String line : Files.readAllLines(SETTINGS_FILE, StandardCharsets.UTF_8)) {
                    if (line.startsWith("assistantFontSize=")) {
                        int v = Integer.parseInt(line.substring("assistantFontSize=".length()).trim());
                        assistantFontSize = Math.max(MIN_FONT_SIZE, Math.min(MAX_FONT_SIZE, v));
                    }
                }
            }
        } catch (Exception ignored) {
            // ostaje podrazumevana velicina
        }
    }

    private void saveSettings() {
        try {
            Files.writeString(SETTINGS_FILE, "assistantFontSize=" + assistantFontSize + System.lineSeparator(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log("Upozorenje: podešavanja nisu sačuvana (" + e.getMessage() + ")");
        }
    }

    // ---- Povratna informacija: "Da li je ovo bilo uspesno odradjeno?" -------------------------------------------------
    // Posle svake obrade prompta asistent pita da li je uspelo. "Da" pojacava nameru (model uci taj primer); "Ne" pita
    // zasto - "Pogresno popunjeno" uci nameru koju korisnik izabere, ostali razlozi (i tekst kod "Drugo") se samo
    // beleze. Sve ide u dnevnik ucenja (vidi agent.LearningLog): vreme, model, upit, tumacenje, namera, odgovor, razlog.
    // Od Zorke 1.6 lekcija prolazi regresioni test (agent.Learner.tryLearn) pre nego sto je model nauci.
    private void askFeedback(String input, Intent intent) {
        // tumacenje se uzima ODMAH (na niti koja je obradila prompt), pre nego sto sledeci prompt postavi svoje
        String interpretation = describeForLog(intent);
        // Zorka 1.7: pita samo kad je model nesiguran (vidi Learner.needsConfirmation); inace nudi samo "Nije dobro?"
        boolean ask = !modelAtLeast(1, 7) || Learner.needsConfirmation(model, input, intent);
        if (!Platform.isFxApplicationThread()) {
            Platform.runLater(() -> askFeedback(input, intent, interpretation, ask));
            return;
        }
        askFeedback(input, intent, interpretation, ask);
    }

    private String describeForLog(Intent intent) {
        ParsedQuery parsed = lastInterpretation;
        return parsed == null ? intent.name() : parsed.withAction(intent, parsed.destination()).toLogString();
    }

    private void askFeedback(String input, Intent intent, String interpretation, boolean ask) {
        if (!ask) {
            // siguran odgovor: nema pitanja ni "Da" (model to vec zna), ali greska i dalje moze da se ispravi
            Button wrong = feedbackButton("Nije dobro?");
            VBox box = new VBox(10, wrong);
            box.setFillWidth(false);
            wrong.setOnAction(e -> askWhyFailed(box, input, intent, interpretation));
            addAssistantCard(box);
            return;
        }
        Label question = assistantText("Da li je ovo bilo uspešno odrađeno?");
        Button yes = feedbackButton("Da");
        Button no = feedbackButton("Ne");
        VBox box = new VBox(10, question, new HBox(8, yes, no));

        yes.setOnAction(e -> {
            // model se ne dotrenirava dok ga pozadinska nit koristi
            if (refuseWhileBusy()) {
                return;
            }
            String result = learnLesson(input, intent, "DA", null, "", interpretation);
            box.getChildren().setAll(assistantText(result != null ? result : "Hvala - zapamćeno je da je ovo bilo tačno."));
        });
        no.setOnAction(e -> askWhyFailed(box, input, intent, interpretation));
        addAssistantCard(box);
    }

    // Uci nameru (potvrdjenu ili ispravljenu) i upisuje je u dnevnik. Zorka 1.6+: lekcija se prvo isproba na kopiji
    // modela (ponovljena dok model ne odgovori tacno na taj upit, vidi Learner.teach) - ako bi model posle nje bio losiji
    // na regresionom skupu (zlatni skup + ranije potvrdjeni upiti), ne uci se. Vraca objasnjenje kad lekcija nije naucena
    // ili nije dovoljna; null znaci da je naucena i da model sada tako odgovara.
    private String learnLesson(String input, Intent predicted, String verdict, Intent correct, String reason, String interpretation) {
        TrainingExample lesson = new TrainingExample(input, correct != null ? correct : predicted);
        LearningLog.Status status = LearningLog.Status.AKTIVNO;
        String refusal = null;
        if (modelAtLeast(1, 6)) {
            Learner.Decision decision = Learner.tryLearn(model, lesson, Learner.regressionSet(safeLessons()));
            if (!decision.accepted()) {
                status = LearningLog.Status.ODBIJENO;
                refusal = "Ovo nisam naučio: model bi posle toga pogrešio na " + decision.broken().size()
                        + " ranije tačnih primera (tačnost " + decision.before().percent() + " → " + decision.after().percent() + ")"
                        + decision.broken().stream().limit(3).map(m -> "\n  • \"" + m.text() + "\" bi postalo " + m.actual())
                        .collect(Collectors.joining())
                        + "\nAko je ipak tako, ispravi i te primere, ili koristi /zaboravi da obrišeš stariju lekciju.";
            } else if (!decision.effective()) {
                refusal = "Zabeleženo, ali ni posle " + decision.repeats() + " ponavljanja ovaj upit još ne tumačim kao "
                        + lesson.intent() + (model.hasAggregateWord(input)
                        ? " - nadjačava ga pravilo agregatne reči (prosek/zbir/najveći...)."
                        : " - ostatak korpusa i dalje jače vuče na drugu stranu; još nekoliko sličnih ispravki će pomoći.");
            }
        }
        recordFeedback(input, predicted, verdict, reason, correct, interpretation, status);
        if (status == LearningLog.Status.AKTIVNO) {
            // model namere = ugradjeni korpus + lekcije iz dnevnika, tacno tim redom (isto kao posle /zaboravi ili pri
            // pokretanju) - lekcija koja zamenjuje raniju odluku o istom upitu tako ne ostavlja trag stare odluke
            Learner.rebuildIntent(model, safeLessons());
            saveModelQuietly();
        }
        return refusal;
    }

    // Model sacuvan pre poslednje izmene dnevnika (ili pre dnevnika uopste) se pravi iznova iz korpusa + lekcija
    private void syncWithLearningLog() {
        List<TrainingExample> lessons = safeLessons();
        if (!java.util.Objects.equals(Learner.signature(lessons), model.getLessonsSignature())) {
            Learner.rebuildIntent(model, lessons);
            saveModelQuietly();
        }
    }

    // Lekcije iz dnevnika; neispravan/nedostupan dnevnik ne sme da obori rad - tada se uci bez njih
    private static List<TrainingExample> safeLessons() {
        try {
            return LEARNING_LOG.lessons();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    private void importLegacyFeedback() {
        try {
            LEARNING_LOG.importLegacyFeedback(FEEDBACK_FILE);
        } catch (IOException | RuntimeException e) {
            // stari feedback.tsv ostaje netaknut; dnevnik krece prazan
        }
    }

    private void askWhyFailed(VBox box, String input, Intent intent, String interpretation) {
        Label question = assistantText("Šta nije u redu?");
        Button wrongData = feedbackButton("Podaci nisu ispravno uneseni");
        Button wrongFill = feedbackButton("Pogrešno popunjeno");
        Button other = feedbackButton("Drugo");
        VBox options = new VBox(6, wrongData, wrongFill, other);
        options.setFillWidth(false);
        box.getChildren().setAll(question, options);
        scrollChatToBottom();

        wrongData.setOnAction(e -> finishFeedback(box, input, intent, "Podaci nisu ispravno uneseni", "", null, interpretation));
        wrongFill.setOnAction(e -> askCorrectIntent(box, input, intent, interpretation));
        other.setOnAction(e -> {
            TextField reason = new TextField();
            reason.setPromptText("Napiši razlog...");
            reason.getStyleClass().add("feedback-input");
            HBox.setHgrow(reason, Priority.ALWAYS);
            Button send = feedbackButton("Pošalji");
            Runnable submit = () -> {
                String text = reason.getText().trim();
                if (!text.isEmpty()) {
                    finishFeedback(box, input, intent, "Drugo", text, null, interpretation);
                }
            };
            send.setOnAction(ev -> submit.run());
            reason.setOnAction(ev -> submit.run());
            box.getChildren().setAll(question, new HBox(8, reason, send));
            scrollChatToBottom();
            Platform.runLater(reason::requestFocus);
        });
    }

    // Sa 4 moguce namere "pogresno" ne znaci vise automatski "suprotno od FILL_FORM/EXTRACT_INFORMATION" - korisnik
    // bira koja je namera zapravo bila u pitanju, i TA se uci (model.train), ne pogadjanje
    private void askCorrectIntent(VBox box, String input, Intent wrongIntent, String interpretation) {
        Label question = assistantText("Šta je ovo trebalo da bude?");
        VBox options = new VBox(6);
        options.setFillWidth(false);
        for (Intent candidate : Intent.values()) {
            if (candidate == wrongIntent) {
                continue;
            }
            Button choice = feedbackButton(intentLabel(candidate));
            choice.setOnAction(e -> finishFeedback(box, input, wrongIntent, "Pogrešno popunjeno", intentLabel(candidate), candidate, interpretation));
            options.getChildren().add(choice);
        }
        box.getChildren().setAll(question, options);
        scrollChatToBottom();
    }

    private String intentLabel(Intent intent) {
        return LearningLog.intentLabel(intent);
    }

    private void finishFeedback(VBox box, String input, Intent intent, String reasonType, String detail, Intent correctIntent,
                                String interpretation) {
        if (correctIntent != null && refuseWhileBusy()) {
            return;
        }
        String reason = reasonType + (detail.isEmpty() ? "" : ": " + detail);
        String learned = "Razlog je zabeležen.";
        if (correctIntent != null) {
            String refusal = learnLesson(input, intent, "NE", correctIntent, reason, interpretation);
            learned = refusal != null ? refusal : "Naučeno: ovakav upit ubuduće tumačim kao " + correctIntent + ".";
        } else {
            recordFeedback(input, intent, "NE", reason, null, interpretation, LearningLog.Status.BELESKA);
        }
        box.getChildren().setAll(assistantText("Hvala na odgovoru. " + learned));
    }

    private void recordFeedback(String input, Intent intent, String verdict, String reason, Intent correct,
                                String interpretation, LearningLog.Status status) {
        try {
            LEARNING_LOG.append(currentModelEntry.name(), input, intent, verdict, correct, reason, interpretation, status);
        } catch (IOException | RuntimeException e) {
            log("Upozorenje: povratna informacija nije zabeležena (" + e.getMessage() + ")");
        }
    }

    private Button feedbackButton(String text) {
        Button b = new Button(text);
        b.getStyleClass().add("feedback-button");
        return b;
    }

    private Label assistantText(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.getStyleClass().add("chat-bubble-text");
        registerAssistantText(l);
        return l;
    }

    // Poruka asistenta koja umesto teksta sadrzi kontrole (dugmad, polje za unos)
    private void addAssistantCard(Node content) {
        if (!Platform.isFxApplicationThread()) {
            Platform.runLater(() -> addAssistantCard(content));
            return;
        }
        Label timeLabel = new Label(LocalTime.now().format(TIME_FORMAT));
        timeLabel.getStyleClass().add("chat-time");
        VBox bubble = new VBox(content);
        bubble.setMaxWidth(480);
        bubble.getStyleClass().addAll("chat-bubble", "chat-bubble-ai");
        HBox row = assistantRow(bubble, timeLabel);
        chatBox.getChildren().add(row);
        animateBubbleIn(row);
        scrollChatToBottom();
    }

    // Dva prolaza - prvi da se rasporedi novi sadrzaj, drugi da se skroluje do kraja (inace ostane malo iznad)
    private void scrollChatToBottom() {
        Platform.runLater(() -> Platform.runLater(() -> chatScroll.setVvalue(1.0)));
    }

    // Glatko (fade + blago klizanje na gore) uvodi svaku novu poruku u cet, umesto da se naglo pojavi
    private void animateBubbleIn(HBox row) {
        row.setOpacity(0);
        row.setTranslateY(10);

        FadeTransition fade = new FadeTransition(Duration.millis(260), row);
        fade.setToValue(1);

        TranslateTransition slide = new TranslateTransition(Duration.millis(260), row);
        slide.setToY(0);

        ParallelTransition entrance = new ParallelTransition(row, fade, slide);
        entrance.play();
    }

    private StackPane buildAvatar() {
        Circle circle = new Circle(15);
        circle.getStyleClass().add("chat-avatar");
        Label letter = new Label(ASSISTANT_NAME.substring(0, 1));
        letter.getStyleClass().add("chat-avatar-label");
        StackPane avatar = new StackPane(circle, letter);
        avatar.setMaxSize(30, 30);
        return avatar;
    }

    private StackPane buildInputPanel() {
        promptField.setPromptText("Napiši prompt...");
        promptField.getStyleClass().add("prompt-field");
        promptField.setWrapText(true);
        promptField.setPrefRowCount(2);
        promptField.setPrefHeight(64);
        VBox.setVgrow(promptField, Priority.ALWAYS);
        promptField.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (slashPopup.isShowing() && handleSlashMenuKey(e)) {
                return;
            }
            if (e.getCode() == KeyCode.ENTER && !e.isShiftDown()) {
                e.consume();
                submitPrompt();
            }
        });
        promptField.textProperty().addListener((obs, was, now) -> updateSlashMenu(now));
        promptField.focusedProperty().addListener((obs, was, focused) -> {
            if (!focused) {
                hideSlashMenu();
            }
        });

        Circle chipDot = new Circle(3);
        chipDot.getStyleClass().add("studio-chip-dot");

        // Meni modela (levo dole) - lista dolazi iz arhive (agent.ModelArchive); trenutno samo "Zorka 1.0" postoji,
        // ali svaka buduca verzija dodata u arhivu (register(...)) se ovde ODMAH pojavljuje, bez ikakve druge izmene.
        // Biranje druge stavke MENJA aktivan model za ostatak sesije (vidi switchModel).
        List<ModelArchive.ModelEntry> availableModels = modelArchive.list();
        ComboBox<String> modelMenu = new ComboBox<>();
        modelMenu.getStyleClass().add("model-menu");
        for (ModelArchive.ModelEntry entry : availableModels) {
            modelMenu.getItems().add(entry.name());
        }
        modelMenu.setValue(currentModelEntry.name());
        modelMenu.valueProperty().addListener((obs, oldName, newName) -> {
            if (newName == null || newName.equals(oldName)) {
                return;
            }
            // model se ne menja dok pozadinska nit radi sa njim - izbor se vraca na stari
            if (busy && !newName.equals(currentModelEntry.name())) {
                refuseWhileBusy();
                Platform.runLater(() -> modelMenu.setValue(currentModelEntry.name()));
                return;
            }
            switchModel(newName, availableModels);
        });

        HBox studioChip = new HBox(6, chipDot, modelMenu);
        studioChip.getStyleClass().add("studio-chip");
        studioChip.setAlignment(Pos.CENTER_LEFT);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        sendButton = new Button("Pošalji  ↑");
        sendButton.getStyleClass().add("send-button");
        sendButton.setDefaultButton(true);
        sendButton.setOnAction(e -> submitPrompt());
        addHoverLift(sendButton, 1.05);

        HBox actionRow = new HBox(studioChip, spacer, sendButton);
        actionRow.setAlignment(Pos.CENTER_LEFT);

        VBox container = new VBox(12, promptField, actionRow);
        container.getStyleClass().add("prompt-container");
        container.setPadding(new Insets(14, 16, 14, 16));

        // Donja traka (puna boja kao gornja) u kojoj stoji polje za prompt
        StackPane bottomBar = new StackPane(container);
        bottomBar.getStyleClass().add("bottom-bar");
        bottomBar.setPadding(new Insets(14, 20, 16, 20));
        return bottomBar;
    }

    // ---- Meni komandi: kad prompt pocne sa "/", iznad polja iskoci lista komandi koje pocinju tako ----------------
    private record SlashCommand(String name, String hint) {
    }

    private static final List<SlashCommand> SLASH_COMMANDS = List.of(
            new SlashCommand("/nauci", "nauči novu reč ili nadimak:  /nauci <reč>  ili  /nauci <nadimak> = <vrednost>"),
            new SlashCommand("/ocisti", "obriši ceo razgovor sa ekrana"),
            new SlashCommand("/provera", "tačnost modela na zlatnom skupu i na tvojim lekcijama (Zorka 1.6)"),
            new SlashCommand("/nauceno", "šta sam naučio iz tvojih odgovora (Zorka 1.6)"),
            new SlashCommand("/zaboravi", "zaboravi naučenu lekciju:  /zaboravi <deo upita>  (Zorka 1.6)"));

    private final javafx.stage.Popup slashPopup = new javafx.stage.Popup();
    private final VBox slashItems = new VBox(2);
    private List<SlashCommand> slashShown = List.of();
    private int slashSelected = 0;

    private void updateSlashMenu(String text) {
        if (text == null || !text.startsWith("/") || text.contains(" ") || text.contains("\n")) {
            hideSlashMenu();
            return;
        }
        String typed = text.toLowerCase(Locale.ROOT);
        slashShown = SLASH_COMMANDS.stream().filter(c -> c.name().startsWith(typed)).toList();
        // vec ukucana cela komanda ("/ocisti") - meni vise nije potreban, Enter je izvrsava
        if (slashShown.isEmpty() || (slashShown.size() == 1 && slashShown.get(0).name().equals(typed))) {
            hideSlashMenu();
            return;
        }
        slashSelected = Math.min(slashSelected, slashShown.size() - 1);
        renderSlashMenu();
        if (!slashPopup.isShowing() && promptField.getScene() != null) {
            if (slashPopup.getContent().isEmpty()) {
                slashItems.getStyleClass().add("slash-menu");
                slashItems.getStylesheets().add(getClass().getResource("/ui/app.css").toExternalForm());
                slashPopup.getContent().add(slashItems);
                slashPopup.setAutoFix(true);
            }
            var bounds = promptField.localToScreen(promptField.getBoundsInLocal());
            slashPopup.show(promptField.getScene().getWindow(), bounds.getMinX(), bounds.getMinY() - 8);
        }
        Platform.runLater(this::positionSlashMenu);
    }

    private void positionSlashMenu() {
        if (slashPopup.isShowing()) {
            var bounds = promptField.localToScreen(promptField.getBoundsInLocal());
            slashPopup.setX(bounds.getMinX());
            slashPopup.setY(bounds.getMinY() - slashItems.getHeight() - 14);
        }
    }

    private void renderSlashMenu() {
        slashItems.getChildren().clear();
        for (int i = 0; i < slashShown.size(); i++) {
            SlashCommand c = slashShown.get(i);
            Label name = new Label(c.name());
            name.getStyleClass().add("slash-name");
            Label hint = new Label(c.hint());
            hint.getStyleClass().add("slash-hint");
            HBox row = new HBox(12, name, hint);
            row.setAlignment(Pos.CENTER_LEFT);
            row.getStyleClass().add("slash-item");
            if (i == slashSelected) {
                row.getStyleClass().add("slash-item-selected");
            }
            row.setOnMouseClicked(e -> acceptSlashCommand(c));
            slashItems.getChildren().add(row);
        }
    }

    private void acceptSlashCommand(SlashCommand c) {
        hideSlashMenu();
        promptField.setText(c.name().equals("/nauci") || c.name().equals("/zaboravi") ? c.name() + " " : c.name());
        promptField.requestFocus();
        promptField.positionCaret(promptField.getText().length());
    }

    private void hideSlashMenu() {
        if (slashPopup.isShowing()) {
            slashPopup.hide();
        }
    }

    // Strelice gore/dole biraju stavku, Tab (ili Enter dok komanda nije potpuna) je unosi, Esc zatvara meni
    private boolean handleSlashMenuKey(javafx.scene.input.KeyEvent e) {
        switch (e.getCode()) {
            case DOWN -> slashSelected = (slashSelected + 1) % slashShown.size();
            case UP -> slashSelected = (slashSelected - 1 + slashShown.size()) % slashShown.size();
            case TAB, ENTER -> {
                e.consume();
                acceptSlashCommand(slashShown.get(slashSelected));
                return true;
            }
            case ESCAPE -> {
                hideSlashMenu();
                e.consume();
                return true;
            }
            default -> {
                return false;
            }
        }
        e.consume();
        renderSlashMenu();
        return true;
    }

    private void submitPrompt() {
        String input = promptField.getText().trim();
        if (input.isEmpty()) {
            return;
        }
        hideSlashMenu();

        // "/ocisti" - brise ceo razgovor sa ekrana (i iz transkripta za "Izvezi razgovor")
        if (input.equalsIgnoreCase("/ocisti")) {
            promptField.clear();
            chatBox.getChildren().clear();
            chatTranscript.clear();
            assistantTexts.clear();
            return;
        }

        // dok prethodni prompt jos radi, novi ostaje u polju (ne gubi se) i ceka
        if (refuseWhileBusy()) {
            return;
        }
        promptField.clear();
        logUser(input);
        runInBackground(() -> processPrompt(input));
    }

    // Obrada prompta - radi na pozadinskoj niti (vidi runInBackground); sve sto dira prozor ide preko log/ui/onFx
    private void processPrompt(String input) {
        if (input.toLowerCase(Locale.ROOT).startsWith("/nauci ")) {
            teach(input.substring(7).trim());
            return;
        }
        if (handleLearningCommand(input)) {
            return;
        }
        lastInterpretation = null;

        // "Spoji ove dokumente u eksel" - od modela Zorka 1.1; spaja prikacene POPUNJENE obrasce (.docx) u jedan Excel.
        // Ako su prikaceni obicni dokumenti sa podacima (nijedan nije prepoznat popunjen obrazac), to nije spajanje nego
        // izvoz pretrage ("izvezi sve iz ovih fajlova u excel") - nastavlja se obicnom obradom ispod
        if (PromptRouter.isMergeFormsRequest(input) || isLearnedMergePhrase(input)) {
            List<File> docx = attachedDocuments.stream()
                    .filter(f -> f.getName().toLowerCase(Locale.ROOT).endsWith(".docx")).toList();
            boolean formsAttached = anyRecognizedFilledForm(docx);
            if (formsAttached || attachedDocuments.isEmpty()) {
                if (!unlimitedDocuments()) {
                    log("Spajanje popunjenih obrazaca u Excel radi samo u modelu \"Zorka 1.1\" ili novijem - izaberi ga u meniju modela dole levo.");
                    return;
                }
                if (!formsAttached) {
                    log("Nema prikačenih Word (.docx) obrazaca za spajanje - dodaj ih desnim klikom na fajl u istoriji (Dodaj u \"Izvuci informacije\" zajedno), prevlačenjem na karticu \"Izvuci informacije\" ili klikom na nju.");
                    return;
                }
                loadFilledFormsAndExport(docx);
                askFeedback(input, Intent.MERGE_DOCUMENTS);
                return;
            }
        }

        // Zorka 1.2: "Popuni uplatnicu sa sledecim podacima: ..." - obrazac se popunjava SAMO iz ukucanih vrednosti
        // (uz ucitanu bazu samo ako prompt izricito kaze "sa sledecim podacima:" - inace "za Luku, iznos = 7000" ostaje baza + ukucano)
        if (modelAtLeast(1, 2) && PromptFormData.looksLikeTypedFill(input)
                && (currentDocument == null || PromptFormData.hasIntro(input))) {
            if (fillFromPromptData(input)) {
                askFeedback(input, Intent.FILL_FORM);
            }
            return;
        }

        Intent predicted = model.classify(input);

        // Uz ucitan sablon i dokument odluku o tome sta prompt znaci donosi PromptRouter (pravila + prepoznavanje
        // glagola, naziva obrasca, pitanja i izjava) - klasifikator namere moze da pogresi, pa se prikazana namera
        // uskladjuje sa tom odlukom
        PromptRouter.Route route = PromptRouter.Route.OTHER;
        boolean formMode = currentDocument != null && currentFormTemplate != null;
        if (formMode) {
            route = router.route(currentDocument, currentFormTemplate, formBaseName(currentFormPath),
                    PdfTemplateFields.aliasesFor(Path.of(currentFormPath).getFileName().toString()), input);
            if (route == PromptRouter.Route.FILL_TEMPLATE || route == PromptRouter.Route.EDIT_TABLE) {
                predicted = Intent.FILL_FORM;
            } else if (route == PromptRouter.Route.ANSWER_QUESTION) {
                predicted = Intent.EXTRACT_INFORMATION;
            }
        }

        // Agregatna rec (prosek/zbir/najveca/najmanja...) je nedvosmislen znak AGGREGATE_QUERY, bez obzira na
        // prethodnu odluku - koristi se i za "Namera:" prikaz i kao trening primer kad korisnik potvrdi odgovor
        // (dispatch u runAction ostaje isti kao za EXTRACT_INFORMATION, samo je oznaka namere preciznija)
        if (model.hasAggregateWord(input)) {
            predicted = Intent.AGGREGATE_QUERY;
        }

        List<String> entities = model.extractEntities(input);

        if (currentDocument == null) {
            // bez dokumenta: prompt koji ne trazi nista sto asistent ume ("napisi mi pesmu") ne trazi ni dokument
            if (!router.looksActionable(input)) {
                log(UNSURE_REPLY);
                return;
            }
            log("Namera: " + predicted + "   Entiteti: " + entities);
            log("(Nijedan dokument nije učitan - prevuci ili odaberi jedan gore.)");
            return;
        }

        log("Namera: " + predicted + "   Entiteti: " + entities);
        lastActionUnsure = false;
        runAction(input, predicted, route, formMode);
        if (!lastActionUnsure) {
            askFeedback(input, predicted);
        }
    }

    // Prompt ne pominje nista iz ucitanih podataka (ni vrednost, ni kolonu, ni rec iz teksta) niti ime/mesto - tada
    // asistent ne ume da odgovori, umesto da vrati "nista nije pronadjeno" ili slucajan red teksta
    private boolean unsureAbout(String query) {
        return !model.referencesData(currentDocument, query) && model.extractEntities(query).isEmpty();
    }

    private void replyUnsure() {
        lastActionUnsure = true;
        log(UNSURE_REPLY);
    }

    // Da li je bar jedan od datih .docx fajlova prepoznat POPUNJEN primerak poznatog obrasca
    private boolean anyRecognizedFilledForm(List<File> docx) {
        for (File f : docx) {
            try (InputStream in = Files.newInputStream(f.toPath());
                 org.apache.poi.xwpf.usermodel.XWPFDocument doc = new org.apache.poi.xwpf.usermodel.XWPFDocument(in)) {
                if (form.DocxFormReader.detectTemplate(doc) != null) {
                    return true;
                }
            } catch (Exception ignored) {
                // nije citljiv .docx - nije obrazac
            }
        }
        return false;
    }

    private void runAction(String input, Intent predicted, PromptRouter.Route route, boolean formMode) {
        if (formMode) {
            if (route == PromptRouter.Route.FILL_TEMPLATE) {
                fillLoadedForm(input);
                return;
            }
            if (route == PromptRouter.Route.ANSWER_QUESTION) {
                handleExtraction(input);
                return;
            }
        }

        // MERGE_DOCUMENTS stize ovde samo kad nema popunjenih obrazaca za spajanje (vidi processPrompt), a prompt sa
        // izricitim odredistem ("... u excel") je izvoz pretrage - nijedno nije izjava koja dodaje red u tabelu
        if (predicted == Intent.EXTRACT_INFORMATION || predicted == Intent.AGGREGATE_QUERY
                || predicted == Intent.MERGE_DOCUMENTS || hasDestinationPhrase(input)) {
            handleExtraction(input);
            return;
        }

        if (attachedDocuments.size() <= 1 && isExcelType(currentDocumentType) && fillExcelData(input)) {
            return;
        }
        if (unsureAbout(input)) {
            replyUnsure();
            return;
        }

        Map<String, String> results = extractor.process(currentDocument, input);
        logResults(results);
        try {
            Path folder = new Filler().fill(results, exportSubject(input));
            log(folder != null ? "Obrazac popunjen, rezultati sačuvani u: " + folder : "Ništa nije pronađeno - obrazac nije napravljen.");
        } catch (IOException e) {
            log("Greška pri upisu na Desktop: " + e.getMessage());
        }
    }
    private boolean isExcelType(Document.DocumentType type) {
        return type == Document.DocumentType.xlsx || type == Document.DocumentType.xls;
    }

    // Pokusava da popuni prazne celije postojeceg reda (na osnovu prepoznate osobe/vrednosti), doda nov red
    // na kraju, i/ili doda potpuno novu kolonu (preko "Kolona = Vrednost" u recenici) u ucitanu Excel tabelu.
    // Ucitani dokument u memoriji se ODMAH azurira, tako da SLEDECA izmena u istoj sesiji nastavlja da radi
    // nad VEC izmenjenim podacima (ne nad originalom). Prva izmena pravi nov fajl na Desktop ("... - dopuna -
    // ..."), original se ne dira; svaka sledeca izmena samo azurira TAJ isti fajl, ne pravi novi svaki put.
    // Vraca false ako recenica nije bila dovoljno informativna - poziva se opsti fallback umesto toga.
    private boolean fillExcelData(String input) {
        AIModel.FillOutcome outcome = model.fillFromStatement(currentDocument, input);
        if (outcome == null || outcome.appliedChanges().isEmpty()) {
            return false;
        }

        TableData table = currentDocument.getTables().get(outcome.tableIndex());
        table.setHeaders(outcome.headers());
        table.setRows(outcome.rows());

        try {
            Path file;
            String savedDesc;
            if (currentWorkingExcelFile == null) {
                file = new Filler().exportUpdatedExcel(outcome.headers(), outcome.rows(), currentDocumentFileName);
                currentWorkingExcelFile = file;
                savedDesc = "Novi Excel fajl sačuvan u: " + file;
            } else {
                new Filler().overwriteExcel(currentWorkingExcelFile, outcome.headers(), outcome.rows());
                file = currentWorkingExcelFile;
                savedDesc = "Fajl ažuriran (nastavljam rad na istom fajlu): " + file;
            }
            if (file == null) {
                return false;
            }
            String changeDesc = String.join(", ", outcome.appliedChanges().entrySet().stream()
                    .map(e -> e.getKey() + " = " + e.getValue())
                    .toList());
            String action = outcome.appendedNewRow() ? "Dodat nov red" : "Popunjeno prazno polje";
            if (!outcome.addedColumns().isEmpty()) {
                action += " (nova kolona: " + String.join(", ", outcome.addedColumns()) + ")";
            }
            log(action + " (" + changeDesc + "). " + savedDesc);
        } catch (IOException e) {
            log("Greška pri upisu Excel fajla: " + e.getMessage());
        }
        return true;
    }

    // Za EXTRACT_INFORMATION prvo proverava da li recenica zapravo daje NOVE podatke za ucitanu Excel tabelu
    // (npr. "Marko Markovic je iz Beograda") - ako da, odmah popuni/doda red i sacuva novi fajl na Desktop,
    // bez daljih pitanja (klasifikacija namere je cesto nesigurna za ovakve izjave, pa se pokusava u oba
    // slucaja). Inace pita korisnika da li zeli rezultat pretrage u cetu ili kao novi Excel fajl (samo sa
    // kolonama koje su stvarno koriscene u upitu, ne cela originalna tabela).
    private void handleExtraction(String input) {
        // Ako prompt IZRICITO kaze odrediste ("... u excel", "... u word"), to je nedvosmislen znak da je
        // ovo IZVOZ pretrage, ne nova izjava o podacima - "opipavanje" da li recenica daje NOVE podatke
        // (fillExcelData) ima smisla SAMO kad odrediste NIJE receno (npr. "Marko Markovic je iz Beograda"
        // bez "u excel"/"u word" je stvarno dvosmisleno). Bez ove provere, "Izdvoj sve iz Beograda u Excel"
        // bi pogresno protumacio "Beograda"/"Excel" kao vrednosti NOVOG reda umesto da izveze pretragu.
        // Agregatna rec ("prosek", "zbir", "najveca"...) je isto tako nedvosmislen znak PITANJA o postojecim
        // podacima - "Prosek plata iz Beograda" NE sme da se protumaci kao nova izjava (dodavanje reda), isto
        // kao ni recenica sa izricitim odredistem
        boolean unambiguousQuery = hasDestinationPhrase(input) || model.hasAggregateWord(input);
        if (!unambiguousQuery && attachedDocuments.size() <= 1 && isExcelType(currentDocumentType) && fillExcelData(input)) {
            return;
        }

        // Odredište rezultata kaze sam prompt ("... u excel", "... u word", "... u cetu"); bez njega ide u cet
        PromptRouter.ResultDestination destination = PromptRouter.resultDestination(input);
        String query = destination == PromptRouter.ResultDestination.CHAT && !hasDestinationPhrase(input)
                ? input : PromptRouter.stripDestination(input);
        if (unsureAbout(query)) {
            replyUnsure();
            return;
        }
        model.clearLastInterpretation();
        switch (destination) {
            case EXCEL -> exportExtractionToExcel(query);
            case WORD -> exportExtractionToWord(query);
            default -> logResults(extractor.process(currentDocument, query));
        }
        // Tumacenje cele recenice (uslovi, opseg, agregat, kolone) - u dnevnik uvek, korisniku od Zorke 1.6
        ParsedQuery parsed = model.lastInterpretation();
        if (parsed != null) {
            lastInterpretation = parsed.withAction(null, destination.name());
            if (modelAtLeast(1, 6) && !parsed.isEmpty()) {
                log("Shvatio sam: " + lastInterpretation.describe());
            }
        }
    }

    // ---- Komande dnevnika ucenja (Zorka 1.6): /provera, /nauceno, /zaboravi <tekst> ----------------------------------
    private boolean handleLearningCommand(String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        boolean check = lower.equals("/provera");
        boolean list = lower.equals("/nauceno");
        boolean forget = lower.equals("/zaboravi") || lower.startsWith("/zaboravi ");
        if (!check && !list && !forget) {
            return false;
        }
        if (!modelAtLeast(1, 6)) {
            log("Ova komanda radi u modelu \"Zorka 1.6\" ili novijem - izaberi ga u meniju modela dole levo.");
            return true;
        }
        if (check) {
            showAccuracy();
        } else if (list) {
            showLessons();
        } else {
            forgetLessons(input.substring("/zaboravi".length()).trim());
        }
        return true;
    }

    // Tacnost na zlatnom skupu (upiti koje model nije video u treningu) i na lekcijama iz dnevnika
    private void showAccuracy() {
        List<TrainingExample> lessons = safeLessons();
        Learner.Report golden = Learner.evaluate(model, Learner.goldenSet());
        Learner.Report learned = Learner.evaluate(model, lessons);
        StringBuilder sb = new StringBuilder("Provera modela \"" + currentModelEntry.name() + "\":\n");
        sb.append("  • zlatni skup (upiti koje nisam video u treningu): ").append(golden.correct()).append("/")
                .append(golden.total()).append(" (").append(golden.percent()).append(")\n");
        sb.append("  • tvoje lekcije iz dnevnika: ").append(learned.correct()).append("/").append(learned.total())
                .append(" (").append(learned.percent()).append(")\n");
        Learner.EntityReport entities = Learner.evaluateEntities(model, Learner.goldenEntitySet());
        sb.append("  • prepoznavanje imena i mesta (zlatni skup): ").append(entities.summary());
        if (model.getFeatureSet() != 0) {
            sb.append("\n  • obeležja: parovi reči, koreni reči, završeci reči (Zorka 1.7)");
        }
        List<Learner.Miss> misses = new ArrayList<>(golden.misses());
        misses.addAll(learned.misses());
        if (!misses.isEmpty()) {
            sb.append("\nGreške:");
            misses.stream().limit(8).forEach(m -> sb.append("\n  • \"").append(m.text()).append("\" → ").append(m.actual())
                    .append(" (treba ").append(m.expected()).append(")"));
            if (misses.size() > 8) {
                sb.append("\n  … i još ").append(misses.size() - 8);
            }
        }
        log(sb.toString());
    }

    private void showLessons() {
        List<LearningLog.Entry> active;
        try {
            active = LEARNING_LOG.entries().stream().filter(LearningLog.Entry::isActiveLesson).toList();
        } catch (RuntimeException e) {
            log("Dnevnik učenja nije moguće pročitati (" + e.getMessage() + ")");
            return;
        }
        // Zorka 1.7: reci koje je asistent sam pokupio, a jos nisu dovoljno puta vidjene da postanu entitet
        StringBuilder pending = new StringBuilder();
        model.getPendingEntities().forEach((word, seen) -> pending.append(pending.length() == 0 ? "" : ", ")
                .append(word).append(" (").append(seen).append("/").append(AIModel.QUARANTINE_SIGHTINGS).append(")"));
        String pendingLine = pending.length() == 0 ? "" : "\nNa čekanju (postaju imena/mesta posle "
                + AIModel.QUARANTINE_SIGHTINGS + " viđenja): " + pending;
        if (active.isEmpty()) {
            log("Još nisam ništa naučio iz tvojih odgovora (dnevnik: " + LEARNING_LOG.file().toAbsolutePath() + ")." + pendingLine);
            return;
        }
        StringBuilder sb = new StringBuilder("Naučene lekcije (" + active.size() + "), poslednje prve:");
        for (int i = active.size() - 1; i >= Math.max(0, active.size() - 15); i--) {
            LearningLog.Entry e = active.get(i);
            sb.append("\n  • \"").append(e.prompt()).append("\" → ").append(e.lessonIntent());
        }
        sb.append(pendingLine);
        sb.append("\nCeo dnevnik: ").append(LEARNING_LOG.file().toAbsolutePath()).append("  ·  /zaboravi <deo upita> briše lekciju");
        log(sb.toString());
    }

    // Zaboravlja lekcije ciji upit sadrzi tekst, pa model namere pravi iznova (korpus + preostale lekcije)
    private void forgetLessons(String text) {
        if (text.isBlank()) {
            log("Napiši šta da zaboravim:  /zaboravi <deo upita>   (lista: /nauceno)");
            return;
        }
        List<LearningLog.Entry> forgotten;
        try {
            forgotten = LEARNING_LOG.forget(text);
        } catch (IOException | RuntimeException e) {
            log("Dnevnik učenja nije moguće izmeniti (" + e.getMessage() + ")");
            return;
        }
        if (forgotten.isEmpty()) {
            log("Nema naučene lekcije koja sadrži \"" + text + "\" (lista: /nauceno).");
            return;
        }
        Learner.rebuildIntent(model, safeLessons());
        saveModelQuietly();
        StringBuilder sb = new StringBuilder("Zaboravljeno (" + forgotten.size() + "):");
        forgotten.stream().limit(10).forEach(e -> sb.append("\n  • \"").append(e.prompt()).append("\" → ").append(e.lessonIntent()));
        sb.append("\nModel je ponovo napravljen od ugrađenog korpusa i preostalih lekcija.");
        log(sb.toString());
    }

    private static boolean hasDestinationPhrase(String input) {
        return !PromptRouter.stripDestination(input).equals(input.replaceAll("\\s{2,}", " ").trim());
    }

    // Na sta se izvezeni fajl odnosi (ide PRVI u ime): osoba/grad/vrednost iz upita, inace naziv ucitanog dokumenta
    private String exportSubject(String query) {
        if (query != null) {
            String entities = model.extractEntities(query).stream()
                    .filter(e -> e != null && !e.isBlank()).limit(2).collect(Collectors.joining(", "));
            if (!entities.isBlank()) {
                return entities;
            }
        }
        if (!attachedDocuments.isEmpty()) {
            String first = attachedDocuments.get(0).getName().replaceFirst("(?i)\\.\\w+$", "");
            return attachedDocuments.size() > 1 ? first + " i drugi" : first;
        }
        return "Podaci";
    }

    // "zahtev-informacije-od-javnog-znacaja.docx" -> "zahtev informacije od javnog znacaja" (za ime spojenog Excela)
    private static String formTemplateTitle(String templateKey) {
        String resource = KNOWN_DOCX_RESOURCES.get(templateKey);
        String file = resource != null ? Path.of(resource).getFileName().toString() : templateKey;
        return file.replaceFirst("(?i)\\.\\w+$", "").replaceAll("[_\\-]+", " ").trim();
    }

    // Rezultat pretrage kao Word (.docx): naslov + tabela sa kolonama koje su stvarno koriscene u upitu
    private void exportExtractionToWord(String input) {
        AIModel.ExtractionTable table = extractor.processForExport(currentDocument, input);
        if (table == null || table.rows().isEmpty()) {
            log("Ništa nije pronađeno - Word fajl nije napravljen.");
            return;
        }
        try {
            Path file = new Filler().exportWord(table.headers(), table.rows(), exportSubject(input), "izvod");
            log(file != null ? "Word fajl sačuvan u: " + file : "Ništa nije pronađeno - Word fajl nije napravljen.");
        } catch (IOException e) {
            log("Greška pri upisu Word fajla: " + e.getMessage());
        }
    }
    private void exportExtractionToExcel(String input) {
        AIModel.ExtractionTable table = extractor.processForExport(currentDocument, input);
        if (table == null || table.rows().isEmpty()) {
            log("Ništa nije pronađeno - Excel fajl nije napravljen.");
            return;
        }
        try {
            Path file = new Filler().exportExcel(table.headers(), table.rows(), exportSubject(input), "izvod");
            log(file != null ? "Excel fajl sačuvan u: " + file : "Ništa nije pronađeno - Excel fajl nije napravljen.");
        } catch (IOException e) {
            log("Greška pri upisu Excel fajla: " + e.getMessage());
        }
    }

    // Popunjavanje je podrzano samo za .docx (prazna polja ___) i .pdf (AcroForm polja ili ___)
    private static boolean isFillableFormType(Document.DocumentType type) {
        return type == Document.DocumentType.docx || type == Document.DocumentType.pdf;
    }

    // Excel sablon se popunjava samo ako je poznat obrazac (budzet) - inace je samo za pregled
    private static boolean isFillableForm(String formPath) {
        Document.DocumentType type = docUtils.determineType(formPath);
        return isFillableFormType(type)
                || (type == Document.DocumentType.xlsx && DocxFormTemplates.has(Path.of(formPath).getFileName().toString()));
    }

    private void fillLoadedForm(String input) {
        if (!isFillableForm(currentFormPath)) {
            log("Ovaj šablon (" + Path.of(currentFormPath).getFileName() + ") se ne može popuniti - podržani su .docx i .pdf šabloni.");
            return;
        }
        fillResolved(extractor.resolveFormFieldsForAll(currentFormTemplate, currentDocument, input));
    }

    // Ugradjeni sabloni koji se mogu popuniti - trazi se onaj koji prompt pominje ("uplatnicu", "nalog za uplatu"...)
    private static final String[] BUNDLED_FILLABLE = {
            "/templates/Nalog_Za_Uplatu.pdf", "/templates/Priznanica_Republicka_Taksa_I_Troskovi_Posebne_Usluge.pdf",
            "/templates/Zahtev-Informacije-Od-Javnog-znacaja.docx", "/templates/Zahtev_Za_Informacije_O_Lokaciji.docx",
            "/templates/Prijava-na-javni-konkurs-2025.docx", "/templates/Predlog-programa.docx",
            "/templates/Prijava-Javni-poziv-ucenicke-zadruge-osnovne-skole-2024.docx",
            "/templates/Predlog-projekta-Javni-poziv-ucenicke-zadruge-osnovne-skole-2024.docx"};

    private String bundledFormMentioned(String input) {
        for (String resource : BUNDLED_FILLABLE) {
            String fileName = Path.of(resource).getFileName().toString();
            List<String> terms = new ArrayList<>(PdfTemplateFields.aliasesFor(fileName));
            terms.add(formBaseName(fileName));
            for (String term : terms) {
                if (term != null && !term.isBlank() && model.mentionsTerm(input, term)) {
                    return resource;
                }
            }
        }
        return null;
    }

    // Zorka 1.2: popunjava obrazac iz podataka UKUCANIH u prompt, bez ucitane baze. Obrazac je ili onaj koji prompt
    // pominje ("uplatnicu" -> Nalog za uplatu, ucitava se sam) ili vec ucitan. Uvodni deo bez naziva polja (ime, adresa,
    // mesto) ide u prvo polje za osobu, "polje = vrednost" u odgovarajuca polja (uz ispravku slovnih gresaka u nazivu polja).
    // Ako je baza ucitana, sluzi SAMO da se vrednostima vrati ispravan pravopis (dijakritici) - redovi se ne traze.
    private boolean fillFromPromptData(String input) {
        // Auto-ucitavanje po pomenutom nazivu SAMO ako NIJE VEC nista ucitano - kad je korisnik vec ucitao (bilo
        // koji, i poznat i nepoznat) sablon, ostaje TAJ isti; slucajno preklapanje reci u recenici sa nazivom
        // NEKOG DRUGOG poznatog obrasca (npr. "конкурс" u naslovu sopstvenog formulara pogadja i "Prijava na
        // javni konkurs 2025") se ignorise
        if (currentFormPath == null) {
            String mentioned = bundledFormMentioned(input);
            if (mentioned != null) {
                doLoadBundledTemplate(mentioned);
            } else if (modelAtLeast(1, 5)) {
                TemplateArchive.TemplateEntry customMentioned = customTemplateMentioned(input);
                if (customMentioned != null) {
                    doLoadCustomTemplate(customMentioned);
                }
            }
        }
        if (currentFormTemplate == null || currentFormPath == null) {
            log("Ne znam koji obrazac da popunim - pomeni ga (npr. \"uplatnicu\") ili učitaj šablon u karticu \"Popuni formular\".");
            return false;
        }
        if (!isFillableForm(currentFormPath)) {
            log("Ovaj šablon (" + Path.of(currentFormPath).getFileName() + ") se ne može popuniti - podržani su .docx i .pdf šabloni.");
            return false;
        }
        PromptFormData.Parsed parsed = PromptFormData.parse(currentFormTemplate, input);
        DocumentData none = new DocumentData(new ArrayList<>(), "");
        List<Map<String, String>> resolved = extractor.resolveFormFieldsForAll(currentFormTemplate, none, parsed.input());
        Map<String, String> row = new LinkedHashMap<>();
        if (parsed.leadValue() != null) {
            row.put(parsed.leadLabel(), parsed.leadValue());
        }
        if (!resolved.isEmpty()) {
            for (Map.Entry<String, String> e : resolved.get(0).entrySet()) {
                row.putIfAbsent(e.getKey(), e.getValue());
            }
        }
        if (row.isEmpty()) {
            log("U promptu nisam našao vrednosti polja. Primer: Popuni uplatnicu sa sledećim podacima: Ime Prezime, Adresa, Mesto; iznos = 300; svrha uplate = Članarina");
            return false;
        }
        restoreSpelling(row);
        teachEntitiesFromRow(row);
        fillResolved(List.of(row));
        return true;
    }

    // Zorka 1.3: "sopstveno ucenje" - vrednosti upisane u polja koja identifikuju osobu/mesto/ustanovu
    // (template.getLookupLabels(), npr. "uplatilac", ili prvo polje kod nepoznatog obrasca - vidi loadFormFile)
    // odmah postaju TRAJNO prepoznati entiteti (agent.AIModel.teachEntity), bez ikakve potvrde korisnika - ovo je
    // bezbedno jer je vrednost DIREKTNO ukucana od strane korisnika za bas to polje, ne pogodjena. Ubuduce ce ista
    // reč (npr. necije ime) biti prepoznata kao entitet i u pretragama i u drugim recenicama.
    private void teachEntitiesFromRow(Map<String, String> row) {
        if (!modelAtLeast(1, 3) || currentFormTemplate == null) {
            return;
        }
        java.util.Set<String> identityFields = currentFormTemplate.getLookupLabels();
        boolean taughtAny = false;
        for (Map.Entry<String, String> e : row.entrySet()) {
            if (identityFields.contains(e.getKey())) {
                taughtAny |= teachNameLikeWords(e.getValue());
            }
        }
        if (taughtAny) {
            saveModelQuietly();
        }
    }

    // Uci samo reci koje LICE na sopstvenu imenicu (pocinju velikim slovom, sadrze slovo, bez cifara) - brojevi
    // racuna/poziva na broj upisani u isto polje (npr. "poziv na broj") se ovako sami preskoce
    private boolean teachNameLikeWords(String value) {
        if (value == null || value.isBlank()) {
            return false;
        }
        boolean any = false;
        for (String word : value.split("[\\s,]+")) {
            if (word.length() >= 3 && Character.isUpperCase(word.codePointAt(0))
                    && word.chars().anyMatch(Character::isLetter) && word.chars().noneMatch(Character::isDigit)) {
                // Zorka 1.7: karantin - rec postaje entitet tek posle QUARANTINE_SIGHTINGS vidjenja, osim ako vec postoji
                // u ucitanim podacima (tada je potvrdjeno da je stvarna vrednost, ne slucajna rec iz polja)
                if (modelAtLeast(1, 7) && !(currentDocument != null && model.anyCellContainsPhrase(currentDocument, word))) {
                    model.observeEntity(word);
                } else {
                    model.teachEntity(word);
                }
                any = true;
            }
        }
        return any;
    }

    // Ukucane reci bez dijakritika ("Sumarski Fakultet", "Vucicevic") dobijaju ispravan oblik ako TACNO ista vrednost
    // (bez obzira na dijakritike i pismo) postoji u ucitanoj bazi
    private void restoreSpelling(Map<String, String> row) {
        if (currentDocument == null) {
            return;
        }
        Map<String, String> known = new HashMap<>();
        for (TableData table : currentDocument.getTables()) {
            for (List<String> r : table.getRows()) {
                for (String cell : r) {
                    if (cell != null && cell.length() > 2 && cell.length() < 80) {
                        known.putIfAbsent(spellKey(cell), cell);
                    }
                }
            }
        }
        for (Map.Entry<String, String> e : row.entrySet()) {
            StringBuilder sb = new StringBuilder();
            for (String line : e.getValue().split("\n", -1)) {
                if (sb.length() > 0) {
                    sb.append("\n");
                }
                StringBuilder ls = new StringBuilder();
                for (String part : line.split(", ", -1)) {
                    if (ls.length() > 0) {
                        ls.append(", ");
                    }
                    ls.append(known.getOrDefault(spellKey(part), part));
                }
                String whole = known.get(spellKey(line));
                sb.append(whole != null ? whole : ls);
            }
            e.setValue(sb.toString());
        }
    }

    private static String spellKey(String s) {
        String latin = grammarUtils.isCyrillic(s) ? grammarUtils.cyrToLat(s) : s;
        return grammarUtils.normalizeForMatch(latin).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").trim();
    }

    // Upisuje vec razresene vrednosti (jedna mapa polje->vrednost po osobi) u ucitani sablon i cuva fajlove
    private void fillResolved(List<Map<String, String>> resolvedFieldsList) {
        try {
            log("Pronađeno osoba za popunjavanje: " + resolvedFieldsList.size());
            // Vrednosti koje ce se STVARNO upisati u polja (prvih nekoliko obrazaca)
            for (int i = 0; i < Math.min(resolvedFieldsList.size(), 3); i++) {
                List<String> parts = new ArrayList<>();
                for (Map.Entry<String, String> e : resolvedFieldsList.get(i).entrySet()) {
                    if (e.getValue() != null && !e.getValue().isBlank()) {
                        parts.add(e.getKey() + " = " + e.getValue().replace("\n", " / "));
                    }
                }
                log("  " + (i + 1) + ". " + String.join(" | ", parts));
            }
            if (resolvedFieldsList.size() > 3) {
                log("  ... i još " + (resolvedFieldsList.size() - 3));
            }
            // Veliki broj fajlova odjednom ("za sve") trazi potvrdu - inace jedan nespretan prompt zatrpa Desktop
            if (resolvedFieldsList.size() > MAX_FORMS_WITHOUT_CONFIRM) {
                int count = resolvedFieldsList.size();
                boolean proceed = onFx(() -> {
                    Alert confirm = new Alert(AlertType.CONFIRMATION);
                    confirm.setTitle("Potvrda");
                    confirm.setHeaderText(null);
                    confirm.setContentText("Biće napravljeno " + count + " popunjenih fajlova. Nastaviti?");
                    Optional<ButtonType> answer = confirm.showAndWait();
                    return answer.isPresent() && answer.get() == ButtonType.OK;
                });
                if (!proceed) {
                    log("Otkazano - nijedan fajl nije napravljen.");
                    return;
                }
            }
            // Polja za koja baza nema odgovarajucu kolonu (ili je ta celija prazna) ostaju prazna - korisniku se kaze koja
            List<String> skippedFields = currentFormTemplate.getFields().stream()
                    .filter(f -> resolvedFieldsList.stream().noneMatch(r -> r.get(f) != null && !r.get(f).isBlank()))
                    .toList();
            if (!resolvedFieldsList.isEmpty() && !skippedFields.isEmpty()) {
                log("Preskočena polja (nema odgovarajuće kolone u bazi ni ukucane vrednosti):\n" + bulletList(skippedFields, 30));
            }
            boolean isPdf = currentFormPath.toLowerCase(Locale.ROOT).endsWith(".pdf");
            Path folder = isPdf
                    ? new Filler().fillPdfFormForAll(currentFormPath, resolvedFieldsList)
                    : new Filler().fillDocxTemplateForAll(currentFormPath, resolvedFieldsList);
            log(folder != null ? "Šablon(i) popunjeni i sačuvani u: " + folder : "Nijedno polje sablona nije moglo da se popuni.");
        } catch (IOException e) {
            log("Greška pri popunjavanju sablona: " + e.getMessage());
        }
    }

    // '/nauci <rec>' uci model novu rec/entitet; '/nauci <nadimak> = <vrednost>' dodaje alias/sinonim.
    // Ako <nadimak> vec postoji sa DRUGACIJOM vrednoscu, prvo trazi potvrdu kroz dijalog - inace bi se stari
    // alias necujno pregazio bez ikakvog traga.
    // "/nauci <moja fraza> = spoji u excel" - korisnikova sopstvena fraza koja spaja prikacene obrasce u Excel; cuva se
    // kao alias u aktivnom modelu (dakle u Zorka 1.1 fajlu), pa ne utice na druge verzije modela
    private static boolean isMergeAliasValue(String value) {
        return grammarUtils.normalizeForMatch(value.trim()).toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").equals("spoji u excel");
    }

    private boolean isLearnedMergePhrase(String input) {
        String in = grammarUtils.normalizeForMatch(input.trim()).toLowerCase(Locale.ROOT);
        for (Map.Entry<String, String> a : model.getAliases().entrySet()) {
            if (a.getKey() != null && a.getValue() != null && isMergeAliasValue(a.getValue())
                    && in.contains(grammarUtils.normalizeForMatch(a.getKey().trim()).toLowerCase(Locale.ROOT))) {
                return true;
            }
        }
        return false;
    }

    private void teach(String rest) {
        if (rest.isEmpty()) {
            log("Napiši: '/nauci <rec>' ili '/nauci <nadimak> = <ispravna vrednost>'.");
            return;
        }
        try {
            if (rest.contains("=")) {
                String[] parts = rest.split("=", 2);
                String alias = parts[0].trim();
                String value = parts[1].trim();
                if (alias.isEmpty() || value.isEmpty()) {
                    log("Format: '/nauci <nadimak> = <ispravna vrednost>'.");
                    return;
                }

                String existing = model.getAliases().get(alias);
                if (existing != null && !existing.equalsIgnoreCase(value) && !confirmAliasOverwrite(alias, existing, value)) {
                    log("Zadržano staro značenje: \"" + alias + "\" = \"" + existing + "\".");
                    return;
                }

                model.addAlias(alias, value);
                saveModelQuietly();
                log(isMergeAliasValue(value)
                        ? "Naučeno: prompt koji sadrži \"" + alias + "\" ubuduće spaja prikačene Word obrasce u Excel (radi u modelu Zorka 1.1)."
                        : "Naučeno: \"" + alias + "\" sada znači isto što i \"" + value + "\".");
            } else {
                model.teachEntity(rest);
                saveModelQuietly();
                log("Naučeno: \"" + rest + "\" će ubuduće biti prepoznato kao entitet.");
            }
        } catch (Exception e) {
            log("Greška pri učenju: " + e.getMessage());
        }
    }

    // Pita korisnika da potvrdi zamenu vec postojeceg aliasa novom vrednoscu - bez ovoga bi '/nauci' necujno
    // pregazio prethodno naucen alias, bez ikakvog traga da je staro znacenje izgubljeno
    private boolean confirmAliasOverwrite(String alias, String existing, String newValue) {
        return onFx(() -> {
            Alert alert = new Alert(AlertType.CONFIRMATION);
            alert.setTitle("Zamena aliasa");
            alert.setHeaderText(null);
            alert.setContentText("\"" + alias + "\" već znači \"" + existing + "\".\nZameniti sa \"" + newValue + "\"?");

            Optional<ButtonType> choice = alert.showAndWait();
            return choice.isPresent() && choice.get() == ButtonType.OK;
        });
    }

    // Lista jedno polje ispod drugog ("  • polje"), najvise "limit" stavki pa "… i još N"
    private static String bulletList(List<String> items, int limit) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(items.size(), limit); i++) {
            if (i > 0) {
                sb.append("\n");
            }
            sb.append("  • ").append(items.get(i));
        }
        if (items.size() > limit) {
            sb.append("\n  … i još ").append(items.size() - limit);
        }
        return sb.toString();
    }

    private void logResults(Map<String, String> results) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> entry : results.entrySet()) {
            if (entry.getValue() == null || entry.getValue().isBlank()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append("\n");
            }
            sb.append("\"").append(entry.getKey()).append("\":");
            for (String row : entry.getValue().split(";\\s*")) {
                sb.append("\n  - ").append(row.trim());
            }
        }
        log(sb.length() > 0 ? sb.toString() : "Ništa nije pronađeno.");
    }

    private void saveModelQuietly() {
        try {
            model.save(modelArchive.saveTarget(currentModelEntry).toString());
        } catch (IOException e) {
            log("Upozorenje: model nije sačuvan (" + e.getMessage() + ")");
        }
    }

    // Menja AKTIVAN model (izbor u meniju levo dole) - ucitava tu verziju sa diska (ili je pravi/dotrenirava od
    // ugradjenog korpusa ako jos nema svoj .bin, isto kao pri pokretanju) i obnavlja ekstraktor/usmerivac koji
    // ga obavijaju (oni cuvaju referencu na model, pa moraju da se naprave iznova).
    private void switchModel(String name, List<ModelArchive.ModelEntry> models) {
        ModelArchive.ModelEntry entry = models.stream().filter(m -> m.name().equals(name)).findFirst().orElse(null);
        if (entry == null || entry.equals(currentModelEntry)) {
            return;
        }
        try {
            model = loadOrBootstrapModel(modelArchive.fileToLoad(entry));
            extractor = new AIInfoExtractor(model);
            router = new PromptRouter(model);
            currentModelEntry = entry;
            syncWithLearningLog();
        } catch (Exception e) {
            log("Greška pri učitavanju modela \"" + name + "\": " + e.getMessage());
        }
    }

    private void log(String text) {
        ui(() -> addBubble(text, false));
    }

    // ---- Pozadinska nit ------------------------------------------------------------------------------------------------

    // Izvrsava na JavaFX niti: odmah ako smo vec na njoj, inace u redu (redosled poruka se cuva)
    private void ui(Runnable action) {
        if (Platform.isFxApplicationThread()) {
            action.run();
        } else {
            Platform.runLater(action);
        }
    }

    // Za dijaloge (potvrda) iz pozadinske niti: pokrene ga na JavaFX niti i saceka odgovor
    private <T> T onFx(java.util.concurrent.Callable<T> action) {
        if (Platform.isFxApplicationThread()) {
            try {
                return action.call();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }
        java.util.concurrent.FutureTask<T> task = new java.util.concurrent.FutureTask<>(action);
        Platform.runLater(task);
        try {
            return task.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        } catch (java.util.concurrent.ExecutionException e) {
            throw new RuntimeException(e.getCause());
        }
    }

    // Da li je pozadinska nit zauzeta - ako jeste, javlja korisniku i vraca true (pozivalac odustaje)
    private boolean refuseWhileBusy() {
        if (busy) {
            log("Sačekaj - još radim na prethodnom zadatku.");
            return true;
        }
        return false;
    }

    // Pokrece zadatak na pozadinskoj niti (poziva se sa JavaFX niti); vraca false ako je nit vec zauzeta
    private boolean runInBackground(Runnable task) {
        if (refuseWhileBusy()) {
            return false;
        }
        setBusy(true);
        worker.submit(() -> {
            try {
                task.run();
            } catch (Throwable t) {
                log("Greška: " + (t.getMessage() != null ? t.getMessage() : t.getClass().getSimpleName()));
            } finally {
                ui(() -> setBusy(false));
            }
        });
        return true;
    }

    private void setBusy(boolean value) {
        busy = value;
        if (sendButton != null) {
            sendButton.setDisable(value);
            sendButton.setText(value ? "Radim…" : "Pošalji  ↑");
        }
    }

    private void logUser(String text) {
        addBubble(text, true);
    }

    private static String formBaseName(String formPath) {
        // Donje crte/crtice u nazivu fajla ("Nalog_Za_Uplatu") postaju razmaci - korisnik pise "nalog za uplatu"
        return Path.of(formPath).getFileName().toString().replaceFirst("(?i)\\.\\w+$", "").replaceAll("[_\\-]+", " ").trim();
    }

    // Podrazumevana (prva) verzija iz arhive - "Zorka 1.0"
    private static AIModel loadOrBootstrapModel() {
        ModelArchive archive = new ModelArchive();
        return loadOrBootstrapModel(archive.fileToLoad(archive.latest()));
    }

    private static AIModel loadOrBootstrapModel(Path modelFile) {
        AIModel model = null;

        if (Files.exists(modelFile)) {
            try {
                model = AIModel.load(modelFile.toString());
            } catch (Exception e) {
                model = null;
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
        }

        // Ugradjeni korpus za klasifikaciju namere (stotine nacina da se trazi popunjavanje obrasca / postavi pitanje):
        // model koji nije treniran ovom verzijom korpusa (novi ili stari ai-model.bin) se jednom dotrenira
        // Lekcije iz dnevnika ucenja se ponovo nauce uz novi korpus - nova verzija korpusa ih vise ne brise
        if (model.getIntentCorpusVersion() < IntentCorpus.VERSION) {
            Learner.rebuildIntent(model, safeLessons());
        }

        // Ugradjeni korpus za klasifikaciju entiteta (vidi EntityCorpus): model koji nije treniran ovom verzijom
        // korpusa (novi, stari ai-model.bin, ili model treniran pre "prev=" obelezja) se jednom dotrenira
        if (model.getEntityCorpusVersion() < EntityCorpus.VERSION) {
            model.retrainEntities(EntityCorpus.examples(), EntityCorpus.VERSION);
        }

        return model;
    }

    public static void main(String[] args) {
        launch(args);
    }
}
