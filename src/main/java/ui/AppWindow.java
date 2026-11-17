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
import javafx.scene.Parent;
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
    private static final Path SETTINGS_FILE = utils.AppPaths.of("settings.dat");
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

    // Novi modeli (Hugo mini, Zorka 3.0, Zorka MEGA): motor Zorke 2.0 + lokalni Qwen preko llama.cpp (paket llm).
    // Qwen dobija samo pitanja koja Zorka 2.0 ne razume i vraca komandu; racuna uvek Papirco. activeTier je null dok je
    // izabran klasicni model (ili dok se Qwen jos pokrece).
    private final llm.LlmServer llmServer = new llm.LlmServer();
    private final llm.LlmAssistant llmAssistant =
            new llm.LlmAssistant(llmServer, new llm.LlmClient(java.time.Duration.ofSeconds(120)), qwenExamples());
    private volatile llm.LlmTier activeTier;
    // Zorka 3.0: sazetak i pitanja o tekstu Word/PDF dokumenta, sa proverom protiv dokumenta (llm.DocumentAssistant)
    private final llm.DocumentAssistant docAssistant =
            new llm.DocumentAssistant(llmServer, new llm.LlmClient(java.time.Duration.ofSeconds(300)));
    // Zorka MEGA: slozeni zahtevi, poredjenje fajlova, pisanje teksta (llm.MegaAssistant); inPlan - koraci plana se ne
    // razbijaju ponovo
    private final llm.MegaAssistant megaAssistant =
            new llm.MegaAssistant(llmServer, new llm.LlmClient(java.time.Duration.ofSeconds(300)), llmAssistant);
    private volatile boolean inPlan;
    // promena menija modela iz koda (vracanje izbora, izbor posle preuzimanja) - listener je preskace
    private boolean menuQuiet;
    // Dokle je stigao Qwen za tekuci zahtev (0 nista, 1 prepis poslat Zorki, 2 komanda) i originalni tekst zahteva -
    // postavljaju se na pocetku zahteva (submitPrompt, askAlternative), ne u processPrompt, jer se prepis obradjuje
    // istim processPrompt-om. pendingRewrite = {original, prepis, JSON prepisa} za potvrdu korisnika.
    private volatile int qwenStage;
    private volatile String qwenOriginal;
    private volatile String[] pendingRewrite;
    private static llm.QwenExamples qwenExamples;

    private static synchronized llm.QwenExamples qwenExamples() {
        if (qwenExamples == null) {
            qwenExamples = new llm.QwenExamples();
        }
        return qwenExamples;
    }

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
    private final SlashCommandMenu slashMenu = new SlashCommandMenu(promptField);

    // Ucenje iz povratne informacije (vidi LearningController) - prozor mu daje samo ono sto mu treba
    private final LearningController learning = new LearningController(new LearningController.Host() {
        @Override
        public AIModel model() {
            return model;
        }

        @Override
        public String modelName() {
            return currentModelEntry.name();
        }

        @Override
        public boolean modelAtLeast(int major, int minor) {
            return AppWindow.this.modelAtLeast(major, minor);
        }

        @Override
        public ParsedQuery lastInterpretation() {
            return lastInterpretation;
        }

        @Override
        public String alternativeModel() {
            llm.LlmTier tier = activeTier;
            return tier != null && currentDocument != null && llmServer.running(tier) ? tier.displayName() : null;
        }

        @Override
        public void verdict(String input, boolean correct) {
            rewriteVerdict(input, correct);
        }

        @Override
        public void askAlternative(String input) {
            llm.LlmTier tier = activeTier;
            runInBackground(() -> {
                qwenStage = 0;
                qwenOriginal = input;
                if (!tryQwen(input, false)) {
                    log((tier != null ? tier.displayName() : "Qwen") + " ni ovo pitanje ne razume - " + UNSURE_REPLY);
                }
            });
        }

        @Override
        public void log(String text) {
            AppWindow.this.log(text);
        }

        @Override
        public Label assistantText(String text) {
            return AppWindow.this.assistantText(text);
        }

        @Override
        public void addAssistantCard(Node content) {
            AppWindow.this.addAssistantCard(content);
        }

        @Override
        public void scrollChatToBottom() {
            AppWindow.this.scrollChatToBottom();
        }

        @Override
        public boolean refuseWhileBusy() {
            return AppWindow.this.refuseWhileBusy();
        }

        @Override
        public void saveModelQuietly() {
            AppWindow.this.saveModelQuietly();
        }
    });

    // Istorija ucitanih fajlova, levo od ceta (vidi HistoryController)
    private final HistoryController history = new HistoryController(new HistoryController.Host() {
        @Override
        public void loadDocumentFile(File file) {
            AppWindow.this.loadDocumentFile(file);
        }

        @Override
        public void loadFormFile(File file) {
            AppWindow.this.loadFormFile(file);
        }

        @Override
        public void log(String text) {
            AppWindow.this.log(text);
        }

        @Override
        public void ui(Runnable action) {
            AppWindow.this.ui(action);
        }

        @Override
        public void addHoverLift(Node node, double scale) {
            AppWindow.this.addHoverLift(node, scale);
        }

        @Override
        public void animateIn(HBox row) {
            AppWindow.this.animateBubbleIn(row);
        }

        @Override
        public void attachFileContextMenu(HBox row, File file, Runnable onRemove) {
            AppWindow.this.attachFileContextMenu(row, file, onRemove);
        }
    });

    // Panel "Cesti sabloni", desno od ceta (vidi TemplatesPanel) - ucitavanje izabranog sablona ostaje ovde
    private final TemplatesPanel templates = new TemplatesPanel(new TemplatesPanel.Host() {
        @Override
        public boolean modelAtLeast(int major, int minor) {
            return AppWindow.this.modelAtLeast(major, minor);
        }

        @Override
        public void loadBundledTemplate(String resourcePath) {
            AppWindow.this.loadBundledTemplate(resourcePath);
        }

        @Override
        public void loadFormFile(File file, boolean recordInHistory) {
            AppWindow.this.loadFormFile(file, recordInHistory);
        }

        @Override
        public void loadCustomTemplate(TemplateArchive.TemplateEntry entry) {
            AppWindow.this.loadCustomTemplate(entry);
        }

        @Override
        public void log(String text) {
            AppWindow.this.log(text);
        }

        @Override
        public void addHoverLift(Node node, double scale) {
            AppWindow.this.addHoverLift(node, scale);
        }

        @Override
        public void animateIn(HBox row) {
            AppWindow.this.animateBubbleIn(row);
        }

        @Override
        public void attachFileContextMenu(HBox row, File file, Runnable onRemove) {
            AppWindow.this.attachFileContextMenu(row, file, onRemove);
        }

        @Override
        public javafx.stage.Window window() {
            return promptField.getScene().getWindow();
        }

        @Override
        public Stage stage() {
            return primaryStage;
        }
    });

    private Stage primaryStage;
    // Podesavanja (iz modala) - zvuk se cuva kao stanje aplikacije, jezik trenutno nema realan efekat
    // (ceo model/gramatika su iskljucivo srpski) pa se bira samo "Srpski" (vidi openSettingsModal)
    private boolean soundEnabled = false;
    // Ceo tekst razgovora (obican tekst, ne UI cvorovi) - koristi se za izvoz u .txt preko gornje trake
    private final List<String> chatTranscript = new ArrayList<>();
    // Linija napretka iznad polja za prompt (vidi ProgressLine)
    private final ProgressLine progress = new ProgressLine();

    private final List<Label> assistantTexts = new ArrayList<>();
    private int assistantFontSize = MIN_FONT_SIZE;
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
        // Faza 2: dnevnik gresaka (logs/papirco-0.log) i hvatanje svake neuhvacene greske - korisnik dobija poruku
        // u cetu umesto tihog pada ili stack trace-a u konzoli
        utils.AppLog.init("Papirco (GUI)");
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            String message = utils.AppLog.userMessage("radu programa (nit " + thread.getName() + ")", error);
            try {
                ui(() -> log(message));
            } catch (RuntimeException ignored) {
                // prozor jos nije spreman - poruka je u dnevniku
            }
        });
        loadSettings();
        I18nUi.install();
        learning.importLegacyFeedback();
        currentModelEntry = modelArchive.latest();
        model = loadOrBootstrapModel(modelArchive.fileToLoad(currentModelEntry));
        learning.syncWithLearningLog();
        extractor = new AIInfoExtractor(model);
        router = new PromptRouter(model);

        // Delovi prozora koji postoje JEDNOM (cet, istorija, sabloni, meni modela, polje za prompt, dugme za slanje)
        historyPanel = history.buildPanel();
        templatesPanel = templates.buildPanel();
        buildOutputPanel();
        initPromptField();
        modelChip = buildModelChip();

        scene = new Scene(buildRoot(), 1260, 640);
        applyStylesheets();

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
                + "  • (Zorka 1.7) Gledam i parove reči, korene i završetke reči (padeže), pa bolje razumem nove formulacije i prepoznajem imena i mesta koja nikad nisam video; \"Da li je ovo bilo uspešno?\" pitam samo kad nisam siguran, a nove reči iz popunjenih polja pamtim tek kad ih vidim 3 puta\n"
                + "  • (Zorka 1.8) Imam sopstvene vektore reči, naučene samo iz teksta ovog projekta: znam da je \"zarada\" isto što i \"plata\", pa \"prosečna zarada\" računam nad kolonom Plata, a kad nisam siguran šta tražiš, pomažu mi rečenice sličnog značenja\n"
                + "  • (Zorka 1.9) Odgovaram na analitička pitanja: brojim (\"Na koliko mesta je lista_1 dobila između 100 i 300 glasova?\"), računam procente i izlaznost, grupišem po opštinama i okruzima, sortiram, pravim rang liste i znam ko je gde pobedio. Znam šta kolone znače (paket konteksta za izborne rezultate), pamtim o kome je bilo reči u prethodnom pitanju, a novo ime naučim kad mi kažeš: \"lista_3 je Dragan Đilas\"\n"
                + "  • (Zorka 2.0) Sama shvatam šta kolone znače u bilo kojoj tabeli - iz naziva i vrednosti: koja kolona je mera, po kojoj se grupiše, koja je naziv reda, a koja šifra koja se ne sabira. Razumem \"ko najviše zarađuje\", \"najstariji\", \"najjeftiniji artikal\", \"koji kupac je potrošio najviše\", \"koliko faktura nije plaćeno\", \"na prvoj godini\" i skraćenice kao \"Kol.\" i \"Jed. cena\"\n\n"
                + "Kako se koristi: prevuci fajl na karticu (ili klikni na nju), pa piši prompt ispod.\n"
                + "Komande: kucaj / da vidiš listu (/nauci, /ocisti, /provera, /nauceno, /zaboravi).");
    }

    // Gornja traka, "lepljiva" za vrh (BorderPane.setTop ostaje fiksiran dok se cet skroluje) - logo krajnje
    // levo, dugmad za izvoz razgovora i podesavanja krajnje desno. Ispod nje idu kartice za prevlacenje fajlova.
    private HBox buildHeader() {
        // Slike se ucitavaju vec u 2x velicini prikaza (za ostre ivice na HiDPI), umesto da ImageView smanjuje veliku sliku
        ImageView icon = new ImageView(new Image(getClass().getResourceAsStream("/ui/ikonica.png"), 128, 128, true, true));
        icon.setPreserveRatio(true);
        icon.setFitHeight(50); // logo: listovi papira sa vostanim pecatom
        icon.setSmooth(true);

        // naziv se pise slovima (serifno pismo, kao naslovi)
        Label wordmark = new Label("Papirco");
        wordmark.getStyleClass().add("brand-wordmark");
        wordmark.getProperties().put(I18nUi.SKIP, Boolean.TRUE);
        HBox brandRow = new HBox(10, icon, wordmark);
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

    // ---- Raspored prozora: kartice, istorija, cet, sabloni, prompt; izgled "skica" po logu (vidi Theme) ------------

    private Scene scene;
    private ScrollPane historyPanel;
    private ScrollPane templatesPanel;
    private HBox modelChip;

    private Parent buildRoot() {
        // Gornja i donja traka su pune boje; izmedju njih je srednji deo sa panelima (kartice, istorija, cet, sabloni)
        BorderPane middle = new BorderPane();
        middle.getStyleClass().add("middle-area");
        middle.setTop(buildTopPanel());
        middle.setLeft(historyPanel);
        middle.setRight(templatesPanel);
        middle.setCenter(chatScroll);

        BorderPane root = new BorderPane();
        root.setTop(buildHeader());
        root.setCenter(middle);
        root.setBottom(buildInputPanel());
        return root;
    }

    private void applyStylesheets() {
        Theme.apply(scene);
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
            log(utils.AppLog.userMessage("izvozu razgovora", e));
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
        langCombo.getItems().addAll(utils.I18n.Lang.SR.label, utils.I18n.Lang.EN.label);
        langCombo.setValue(utils.I18n.language().label);
        langCombo.getStyleClass().add("settings-combo");
        langCombo.setMaxWidth(Double.MAX_VALUE);
        // jezik se menja odmah (ceo prozor, vidi I18nUi) i pamti; na engleskom Papirco razume i engleske zahteve
        langCombo.valueProperty().addListener((obs, oldValue, newValue) -> {
            if (newValue != null && !newValue.equals(oldValue)) {
                utils.I18n.setLanguage(utils.I18n.Lang.of(newValue));
                saveSettings();
            }
        });

        // Velicina teksta poruka asistenta: od dosadasnje (najmanje) do tek malo vece; menja SAMO slova u porukama,
        // ne velicinu polja/panela - oblacici prelamaju tekst i ostaju u svom prostoru
        Label fontLabel = new Label("Veličina teksta poruka asistenta");
        fontLabel.getStyleClass().add("settings-label");
        Label small = new Label("A");
        small.setStyle("-fx-font-size: " + MIN_FONT_SIZE + "px;");
        small.getStyleClass().add("settings-label");
        Label big = new Label("A");
        big.setStyle("-fx-font-size: " + MAX_FONT_SIZE + "px;");
        big.getStyleClass().add("settings-label");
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
        // licence komponenti (Qwen3, llama.cpp, font, biblioteke) - obaveza za komercijalnu upotrebu je da budu dostupne
        Button licensesButton = new Button("Licence");
        licensesButton.getStyleClass().add("send-button");
        licensesButton.setOnAction(e -> LicensesWindow.show(modal));
        Region closeSpacer = new Region();
        HBox.setHgrow(closeSpacer, Priority.ALWAYS);
        HBox closeRow = new HBox(8, licensesButton, closeSpacer, closeButton);
        closeRow.setAlignment(Pos.CENTER_RIGHT);

        VBox panel = new VBox(16, title, soundCheck, new VBox(6, langLabel, langCombo), new VBox(6, fontHeader, sliderRow), closeRow);
        panel.getStyleClass().add("settings-panel");
        panel.setMaxHeight(Region.USE_PREF_SIZE); // visina po sadrzaju, da senka panela ne bude odsecena
        panel.setPadding(new Insets(22));
        panel.setPrefWidth(300);
        panel.setOpacity(0);
        panel.setScaleX(0.92);
        panel.setScaleY(0.92);

        StackPane root = new StackPane(panel);
        root.setStyle("-fx-background-color: transparent;");

        Scene scene = new Scene(root, 340, 400, Color.TRANSPARENT);
        Theme.apply(scene);
        modal.setScene(scene);

        modal.setOnShown(e -> {
            modal.setX(primaryStage.getX() + (primaryStage.getWidth() - 340) / 2);
            modal.setY(primaryStage.getY() + (primaryStage.getHeight() - 400) / 2);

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
            case xlsx, xls -> "#dfe9dc";
            case docx, doc -> "#dde4ee";
            case pdf -> "#efdcd6";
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

    // Izmereno (Faza 2): do 300.000 redova odgovori stizu za najvise nekoliko sekundi; preko toga program radi (do 1.000.000
    // redova, fajl do 100 MB - vidi ExcelParser), ali uz upozorenje da odgovori traju duze
    static final int LARGE_TABLE_ROWS = 300_000;

    // Klik/prevlacenje na karticu, red istorije, meni desnog klika - citanje fajla ide na pozadinsku nit
    private void loadDocumentFile(File file) {
        runInBackground(() -> doLoadDocumentFile(file));
    }

    private void doLoadDocumentFile(File file) {
        try {
            Document.DocumentType type = docUtils.determineType(file.getName());
            Document document = new Document(file.getName(), file.getAbsolutePath(), type);
            progress.phase("Učitavam " + file.getName() + "…");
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
            int rows = currentDocument.getTables().stream().mapToInt(t -> t.getRows().size()).sum();
            utils.AppLog.info("Učitan dokument " + file.getName() + " (" + file.length() / 1024 + " KB, " + rows + " redova)");
            if (rows > LARGE_TABLE_ROWS) {
                log("Napomena: tabela ima " + String.format(java.util.Locale.ROOT, "%,d", rows).replace(',', '.')
                        + " redova - radim, ali odgovor može da traje i do 15 sekundi. Za brži rad podeli fajl ili izbaci kolone koje ne koristiš.");
            }
            pulseCard(extractCard);
            animateCardColor(extractColorOverlay, type);
            history.add(file, type, false);
        } catch (Exception e) {
            log(utils.AppLog.userMessage("učitavanju dokumenta", e));
        }
    }

    // Otvara birac fajlova za VISE dokumenata odjednom (klik na praznu karticu "Izvuci informacije" ili "Dodaj fajlove" u modalu) - dodaju se PREKO vec
    // ucitanog dokumenta, do najvise MAX_ATTACHED_DOCUMENTS ukupno u ovoj sesiji
    private void chooseDocuments() {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(utils.I18n.t(unlimitedDocuments() ? "Dodaj dokumente" : "Dodaj dokumente (do " + MAX_ATTACHED_DOCUMENTS + ")"));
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
            history.add(file, lastType, false);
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
            int loaded = 0;
            for (File file : attachedDocuments) {
                progress.step("Učitavam " + file.getName(), loaded++, attachedDocuments.size());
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
            log(utils.AppLog.userMessage("učitavanju prikačenih dokumenata", e));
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
            chooser.setTitle(utils.I18n.t(unlimitedDocuments() ? "Dodaj dokumente" : "Dodaj dokumente (do " + MAX_ATTACHED_DOCUMENTS + ")"));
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
        panel.setMaxHeight(Region.USE_PREF_SIZE); // visina po sadrzaju, da senka panela ne bude odsecena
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
        Theme.apply(scene);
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

            int readForms = 0;
            for (File f : files) {
                progress.step("Čitam popunjene obrasce", readForms++, files.size());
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
                    log(utils.AppLog.userMessage("čitanju " + f.getName(), ex));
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
            log(utils.AppLog.userMessage("spajanju obrazaca", ex));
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
                history.add(file, type, true);
            }
        } catch (Exception e) {
            log(utils.AppLog.userMessage("učitavanju šablona", e));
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
            log(utils.AppLog.userMessage("otvaranju šablona", e));
        }
    }

    // Da li prompt pominje naziv/nadimak NEKOG registrovanog korisnickog sablona - isto kao bundledFormMentioned,
    // ali za sablone napravljene u Uredjivacu sablona (vidi TemplateArchive)
    private TemplateArchive.TemplateEntry customTemplateMentioned(String input) {
        for (TemplateArchive.TemplateEntry entry : new TemplateArchive().list()) {
            CustomTemplateCodec.CustomTemplate meta = TemplatesPanel.peekMetadata(entry);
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
            log(utils.AppLog.userMessage("otvaranju šablona", e));
        }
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
                Platform.runLater(() -> log(utils.AppLog.userMessage("otvaranju fajla", ex)));
            }
        }, "open-file");
        opener.setDaemon(true);
        opener.start();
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
        chatTranscript.add("[" + time + "] " + (isUser ? (utils.I18n.english() ? "You" : "Vi") : ASSISTANT_NAME) + ": "
                + (isUser ? text : utils.I18n.message(text)));
        if (!isUser && soundEnabled) {
            java.awt.Toolkit.getDefaultToolkit().beep();
        }

        Label bubble = new Label(text);
        if (isUser) {
            bubble.getProperties().put(I18nUi.SKIP, Boolean.TRUE); // tekst korisnika se ne prevodi
        }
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
                    } else if (line.startsWith("language=")) {
                        utils.I18n.setLanguage(utils.I18n.Lang.of(line.substring("language=".length()).trim()));
                    }
                }
            }
        } catch (Exception ignored) {
            // ostaje podrazumevana velicina
        }
    }

    private void saveSettings() {
        try {
            Files.writeString(SETTINGS_FILE, "assistantFontSize=" + assistantFontSize + System.lineSeparator()
                    + "language=" + utils.I18n.language().code + System.lineSeparator(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            log(utils.AppLog.warning("podešavanja nisu sačuvana", e));
        }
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

    // Polje za prompt i dugme za slanje - podesavaju se JEDNOM (inace bi se posle promene izgleda prompt slao dvaput)
    private void initPromptField() {
        promptField.setPromptText("Napiši prompt...");
        promptField.getStyleClass().add("prompt-field");
        promptField.setWrapText(true);
        promptField.setPrefRowCount(2);
        promptField.setPrefHeight(64);
        VBox.setVgrow(promptField, Priority.ALWAYS);
        promptField.addEventFilter(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (slashMenu.isShowing() && slashMenu.handleSlashMenuKey(e)) {
                return;
            }
            if (e.getCode() == KeyCode.ENTER && !e.isShiftDown()) {
                e.consume();
                submitPrompt();
            }
        });
        promptField.textProperty().addListener((obs, was, now) -> slashMenu.updateSlashMenu(now));
        promptField.focusedProperty().addListener((obs, was, focused) -> {
            if (!focused) {
                slashMenu.hideSlashMenu();
            }
        });

        sendButton = new Button(sendText(false));
        sendButton.getStyleClass().add("send-button");
        sendButton.setDefaultButton(true);
        sendButton.setOnAction(e -> submitPrompt());
        addHoverLift(sendButton, 1.05);
    }

    // Tekst dugmeta za slanje (i dok Papirco radi)
    private String sendText(boolean working) {
        return working ? "Radim…" : "Pošalji  ↑";
    }

    private HBox buildModelChip() {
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
        // novi modeli (Qwen) idu posle klasicnih, sa potrebnom memorijom u nazivu
        for (llm.LlmTier tier : llm.LlmTier.values()) {
            modelMenu.getItems().add(tier.menuLabel());
        }
        modelMenu.setValue(currentMenuName());
        modelMenu.valueProperty().addListener((obs, oldName, newName) -> {
            if (newName == null || newName.equals(oldName) || menuQuiet) {
                return;
            }
            // model se ne menja dok pozadinska nit radi sa njim - izbor se vraca na stari
            if (busy && !newName.equals(currentMenuName())) {
                refuseWhileBusy();
                Platform.runLater(() -> modelMenu.setValue(currentMenuName()));
                return;
            }
            llm.LlmTier tier = llm.LlmTier.fromName(newName);
            if (tier == null) {
                stopLlm();
                switchModel(newName, availableModels);
            } else {
                selectTier(tier, modelMenu, availableModels);
            }
        });

        HBox studioChip = new HBox(6, chipDot, modelMenu);
        studioChip.getStyleClass().add("studio-chip");
        studioChip.setAlignment(Pos.CENTER_LEFT);
        return studioChip;
    }

    // Klasicni izgled: donja traka sa poljem za prompt, menijem modela i dugmetom "Pošalji"
    private StackPane buildInputPanel() {
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox actionRow = new HBox(modelChip, spacer, sendButton);
        actionRow.setAlignment(Pos.CENTER_LEFT);

        // linija napretka (vidljiva samo dok Papirco radi) - sta radi i koliko je gotovo
        VBox container = new VBox(12, progress, promptField, actionRow);
        container.getStyleClass().add("prompt-container");
        container.setPadding(new Insets(14, 16, 14, 16));

        // Donja traka (puna boja kao gornja) u kojoj stoji polje za prompt
        StackPane bottomBar = new StackPane(container);
        bottomBar.getStyleClass().add("bottom-bar");
        bottomBar.setPadding(new Insets(14, 20, 16, 20));
        return bottomBar;
    }

    private void submitPrompt() {
        String input = promptField.getText().trim();
        if (input.isEmpty()) {
            return;
        }
        slashMenu.hideSlashMenu();

        // "/licence" - tekstovi licenci komponenti (isto kao dugme u Podesavanjima)
        if (input.equalsIgnoreCase("/licence")) {
            promptField.clear();
            LicensesWindow.show(primaryStage);
            return;
        }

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
        runInBackground(() -> {
            qwenStage = 0;
            qwenOriginal = input;
            progress.phase(ASSISTANT_NAME + " obrađuje zahtev…");
            processPrompt(forZorka(input));
        });
    }

    // Papirco na engleskom: engleski zahtev -> srpski oblik za Zorku (reci iz podataka ostaju); Qwen dobija original
    private String forZorka(String input) {
        if (utils.I18n.english() && agent.EnglishPrompt.looksEnglish(input)) {
            String sr = agent.EnglishPrompt.toSerbian(input, currentDocument);
            utils.AppLog.info("Engleski zahtev: " + input + "  ->  " + sr);
            return sr;
        }
        return input;
    }

    // Reci korisnika za Qwen (pisanje, plan, poredjenje): na engleskom original, ne prevod za Zorku
    private String userWords(String input) {
        String o = qwenOriginal;
        return utils.I18n.english() && o != null && agent.EnglishPrompt.looksEnglish(o) ? o : input;
    }

    // Obrada prompta - radi na pozadinskoj niti (vidi runInBackground); sve sto dira prozor ide preko log/ui/onFx
    private void processPrompt(String input) {
        if (input.toLowerCase(Locale.ROOT).startsWith("/nauci ")) {
            teach(input.substring(7).trim());
            return;
        }
        if (learning.handleLearningCommand(input)) {
            return;
        }
        lastInterpretation = null;

        // Zorka 1.9: "lista_3 je Dragan Djilas", "izlaznost je glasali_biraci / upisani_biraci" - kontekst ucitane tabele
        // (pamti se u kontekst.tsv, vidi agent.DataContext); takva recenica nije izjava koja dodaje red u tabelu
        if (modelAtLeast(1, 9) && currentDocument != null) {
            String learned = model.learnContextStatement(currentDocument, input);
            if (learned != null) {
                log(learned);
                return;
            }
        }

        // Zorka 2.0+: "Koliko puta se rec Grand pojavljuje u dokumentu?" - tacan broj pojavljivanja (agent.WordCounter)
        if (modelAtLeast(2, 0) && countWords(input)) {
            return;
        }
        // Zorka 2.0+: dve prikacene verzije iste tabele - "Šta je poskupelo?", "Šta je novo?" (agent.TableCompare, tacno)
        if (modelAtLeast(2, 0) && attachedDocuments.size() == 2 && compareTables(input)) {
            return;
        }
        // Zorka 2.0+: "Ko je najduže zaposlen?", "Koliko je zaposleno 2024?" - kolona sa datumima (agent.DateQuery)
        if (modelAtLeast(2, 0) && currentDocument != null && currentFormTemplate == null) {
            String dated = agent.DateQuery.answer(currentDocument, input);
            if (dated != null) {
                utils.AppLog.info("Namera: pitanje o datumu");
                lastActionUnsure = true;
                log(dated);
                return;
            }
        }

        // Zorka 3.0: "Sažmi dokument", "Šta piše u ovom ugovoru?" - Zorka ne ume da sazima; radi Qwen, uz proveru brojeva
        if (documentModelReady() && llm.DocumentAssistant.isSummaryRequest(input)) {
            summarizeDocument();
            return;
        }

        // Zorka MEGA: poredjenje prikacenih fajlova, pisanje teksta iz podataka, slozen zahtev u vise koraka
        if (megaReady() && !inPlan) {
            if (attachedDocuments.size() >= 2 && llm.MegaAssistant.isCompare(input) && compareFiles(userWords(input))) {
                return;
            }
            if (llm.MegaAssistant.isWriting(input)) {
                writeText(userWords(input));
                return;
            }
            if (llm.MegaAssistant.isCompound(input) && runPlan(userWords(input))) {
                return;
            }
        }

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
                learning.askFeedback(input, Intent.MERGE_DOCUMENTS);
                return;
            }
        }

        // Zorka 1.2: "Popuni uplatnicu sa sledecim podacima: ..." - obrazac se popunjava SAMO iz ukucanih vrednosti
        // (uz ucitanu bazu samo ako prompt izricito kaze "sa sledecim podacima:" - inace "za Luku, iznos = 7000" ostaje baza + ukucano)
        if (modelAtLeast(1, 2) && PromptFormData.looksLikeTypedFill(input)
                && (currentDocument == null || PromptFormData.hasIntro(input))) {
            if (fillFromPromptData(input)) {
                learning.askFeedback(input, Intent.FILL_FORM);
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
        // Zorka 1.9: pitanje na koje odgovara analitika (brojanje, procenat, grupe, sortiranje, pobede...) je pitanje o
        // podacima - nikad popunjavanje obrasca ni dodavanje reda
        if (modelAtLeast(1, 9) && currentDocument != null && route != PromptRouter.Route.FILL_TEMPLATE
                && route != PromptRouter.Route.EDIT_TABLE && model.isAnalyticQuery(currentDocument, input)) {
            predicted = Intent.AGGREGATE_QUERY;
        }

        // pitanje bez glagola popunjavanja i bez ucitanog sablona je pitanje - ne pravi se fajl na Desktopu
        if (!formMode && predicted == Intent.FILL_FORM && router.isPlainQuestion(input)) {
            predicted = Intent.EXTRACT_INFORMATION;
        }

        List<String> entities = model.extractEntities(input);

        if (currentDocument == null) {
            // bez dokumenta: prompt koji ne trazi nista sto asistent ume ("napisi mi pesmu") ne trazi ni dokument
            if (!router.looksActionable(input)) {
                log(UNSURE_REPLY);
                return;
            }
            utils.AppLog.info("Namera: " + predicted + "   Entiteti: " + entities);
            log("(Nijedan dokument nije učitan - prevuci ili odaberi jedan gore.)");
            return;
        }

        utils.AppLog.info("Namera: " + predicted + "   Entiteti: " + entities); // u cetu samo konacan odgovor
        lastActionUnsure = false;
        runAction(input, predicted, route, formMode);
        if (!lastActionUnsure) {
            learning.askFeedback(input, predicted);
        }
    }

    // Poredjenje dve prikacene tabele; false - zahtev nije poredjenje ili tabele nemaju sta da se uporedi
    private boolean compareTables(String input) {
        if (agent.TableCompare.kind(input) == null) {
            return false;
        }
        try {
            List<agent.TableCompare.Named> tables = new ArrayList<>();
            for (File f : attachedDocuments) {
                progress.step("Čitam fajlove za poređenje", tables.size(), attachedDocuments.size());
                DocumentData d = new DocumentService().parse(new Document(f.getName(), f.getAbsolutePath(),
                        docUtils.determineType(f.getName())));
                if (d.getTables().isEmpty()) {
                    return false;
                }
                tables.add(new agent.TableCompare.Named(f.getName().replaceFirst("(?i)\\.\\w+$", ""), d.getTables().get(0)));
            }
            String answer = agent.TableCompare.answer(tables.get(0), tables.get(1), input);
            if (answer == null) {
                return false;
            }
            utils.AppLog.info("Namera: poređenje tabela   " + agent.TableCompare.kind(input));
            lastActionUnsure = true;
            log(answer);
            return true;
        } catch (Exception e) {
            log(utils.AppLog.userMessage("poređenju fajlova", e));
            return true;
        }
    }

    // Broj pojavljivanja reci/izraza; false - prompt nije takav zahtev. PDF tekst vec sadrzi svoje tabele (ne broje se dvaput)
    private boolean countWords(String input) {
        String term = agent.WordCounter.term(input);
        if (term == null) {
            return false;
        }
        lastActionUnsure = true;
        utils.AppLog.info("Namera: brojanje reci   Trazeno: " + term);
        if (currentDocument == null) {
            log("(Nijedan dokument nije učitan - prevuci ili odaberi jedan gore.)");
            return true;
        }
        try {
            if (attachedDocuments.size() > 1) {
                Map<String, agent.WordCounter.Count> perFile = new LinkedHashMap<>();
                for (File f : attachedDocuments) {
                    progress.step("Brojim reč „" + term + "”", perFile.size(), attachedDocuments.size());
                    Document.DocumentType type = docUtils.determineType(f.getName());
                    DocumentData d = new DocumentService().parse(new Document(f.getName(), f.getAbsolutePath(), type));
                    perFile.put(f.getName(), agent.WordCounter.count(d, term, type != Document.DocumentType.pdf));
                }
                log(agent.WordCounter.answerFiles(term, perFile));
            } else {
                log(agent.WordCounter.answer(agent.WordCounter.count(currentDocument, term,
                        currentDocumentType != Document.DocumentType.pdf), null));
            }
        } catch (Exception e) {
            log(utils.AppLog.userMessage("brojanju reči", e));
        }
        return true;
    }

    // Prompt ne pominje nista iz ucitanih podataka (ni vrednost, ni kolonu, ni rec iz teksta) niti ime/mesto - tada
    // asistent ne ume da odgovori, umesto da vrati "nista nije pronadjeno" ili slucajan red teksta
    private boolean unsureAbout(String query) {
        return !model.referencesData(currentDocument, query) && model.extractEntities(query).isEmpty();
    }

    // Zorka 2.0 ne razume pitanje: uz novi model (Hugo mini / Zorka 3.0 / Zorka MEGA) pitanje dobija Qwen, koji vraca
    // komandu nad tabelom, a Papirco racuna odgovor; bez njega (ili kad ni on ne razume) - "Nisam siguran..."
    private void replyUnsure(String query) {
        lastActionUnsure = true;
        if (tryQwen(query, false)) {
            return;
        }
        log(UNSURE_REPLY);
    }

    // Pitanje za Qwen (Hugo mini / Zorka 3.0 / Zorka MEGA): true kad je on dao odgovor (ispisan, uz pitanje "Da li je
    // odgovor tacan?"). Podrazumevano Qwen dobija pitanje tek kad Zorka 2.0 kaze "Nisam siguran" (ili kad korisnik na
    // njen odgovor klikne "Netacan odgovor - pitaj ...") - izmereno (agent.QwenEval): Hugo mini PRVI je bio losiji od
    // Zorke na postojecim skupovima (34/40, 19/30, 14/20), a Zorka prva pa Hugo mini bolja na slobodnim pitanjima (47/60
    // naspram 45/60) bez gubitka (40/40, 29/30, 19/20). -Dpapirco.llm.strategy=qwen-first: Qwen prvi (tabele bez paketa
    // konteksta) - za vece modele, kad merenje pokaze da su bolji od Zorke.
    //
    // Qwen koristi Zorkine funkcije, u dva koraka (svaki najvise jednom po zahtevu - qwenStage):
    //  1. PREPIS: Qwen prepise zahtev jasnim srpskim, recima iz tabele/obrasca ("kolko zaradjuju u bg" -> "Kolika je
    //     prosecna Plata za Beograd?") i bira akciju (pitanje, izvoz, popuni_obrazac, dopuna_tabele, nepoznato); prepis
    //     se obradjuje kao obican prompt - Zorka tada koristi SVE sto ume (analitika, kontekst izbora, obrasci, izvoz,
    //     dopuna tabele, naucena imena). "nepoznato" -> "Nisam siguran...".
    //  2. KOMANDA: ako Zorka ni prepis ne razume, Qwen daje komandu nad tabelom koju racuna llm.CommandExecutor.
    private boolean tryQwen(String query, boolean plainTablesOnly) {
        llm.LlmTier tier = activeTier;
        if (qwenStage >= 2 || tier == null || currentDocument == null || !llmServer.running(tier)) {
            return false;
        }
        if (plainTablesOnly && (!"qwen-first".equals(System.getProperty("papirco.llm.strategy"))
                || hasContextPack(currentDocument))) {
            return false;
        }
        String original = qwenOriginal != null ? qwenOriginal : query;
        // Zorka 3.0, dokument bez tabela (ugovor, zapisnik, pravilnik): pitanje o tekstu, odgovor uz citat iz dokumenta
        if (qwenStage < 2 && documentModelReady() && currentDocument.getTables().isEmpty()) {
            qwenStage = 2;
            return answerFromText(tier, original);
        }
        if (qwenStage == 0) {
            qwenStage = 1;
            try {
                String formName = currentFormTemplate != null && currentFormPath != null ? formBaseName(currentFormPath) : null;
                List<String> formFields = currentFormTemplate != null ? currentFormTemplate.getFields() : null;
                progress.phase(tier.displayName() + " prepisuje zahtev za Zorku…");
                llm.LlmAssistant.Rewrite rw = llmAssistant.rewrite(currentDocument, formName, formFields, original);
                if (rw != null && rw.unknown()) {
                    return false;
                }
                if (rw != null && !normalizedEquals(rw.request(), original)) {
                    utils.AppLog.info(tier.displayName() + " prepis: " + rw.action() + " | " + rw.request());
                    pendingRewrite = new String[]{original, rw.request(),
                            llm.Json.write(java.util.Map.of("akcija", rw.action(), "zahtev", rw.request()))};
                    progress.phase(ASSISTANT_NAME + " obrađuje prepisan zahtev…");
                    processPrompt(rw.request());
                    lastActionUnsure = true; // Zorka je vec pitala za svoj odgovor; ovde se ne pita jos jednom
                    return true;
                }
            } catch (IOException | RuntimeException e) {
                log(utils.AppLog.warning(tier.displayName() + " nije odgovorio", e));
                return false;
            }
        }
        qwenStage = 2;
        return qwenCommand(tier, original);
    }

    // Izabran model sa dokumentima (Zorka 3.0 / MEGA), pokrenut, i ucitan dokument sa dovoljno teksta
    private boolean documentModelReady() {
        llm.LlmTier tier = activeTier;
        return tier != null && tier.documents() && currentDocument != null && currentDocument.getText() != null
                && currentDocument.getText().strip().length() >= llm.DocumentAssistant.MIN_TEXT && llmServer.running(tier);
    }

    // Izabrana Zorka MEGA, pokrenuta, i ucitan bar jedan dokument
    private boolean megaReady() {
        llm.LlmTier tier = activeTier;
        return tier != null && tier.advanced() && currentDocument != null && llmServer.running(tier);
    }

    // "uporedi januar i februar": ista komanda nad svakim prikacenim fajlom (prva tabela svakog fajla)
    private boolean compareFiles(String input) {
        try {
            List<llm.MegaAssistant.NamedTable> files = new ArrayList<>();
            int read = 0;
            for (File f : attachedDocuments) {
                progress.step("Čitam fajlove za poređenje", read++, attachedDocuments.size());
                DocumentData d = new DocumentService().parse(new Document(f.getName(), f.getAbsolutePath(),
                        docUtils.determineType(f.getName())));
                if (!d.getTables().isEmpty()) {
                    files.add(new llm.MegaAssistant.NamedTable(f.getName().replaceFirst("(?i)\\.\\w+$", ""), d.getTables().get(0)));
                }
            }
            if (files.size() < 2) {
                return false;
            }
            progress.phase(activeTier.displayName() + " poredi " + files.size() + " fajla…");
            String result = megaAssistant.compare(files, input);
            lastActionUnsure = true;
            log(result != null ? result : UNSURE_REPLY);
            return true;
        } catch (Exception e) {
            log(utils.AppLog.warning(activeTier.displayName() + " nije uporedio fajlove", e));
            return true;
        }
    }

    // "napiši kratak izveštaj o platama po sektorima": tekst iz izracunatih cinjenica, u cetu i kao Word na Desktopu
    private void writeText(String input) {
        llm.LlmTier tier = activeTier;
        lastActionUnsure = true;
        try {
            progress.phase(tier.displayName() + " piše tekst…");
            llm.MegaAssistant.Written w = megaAssistant.write(currentDocument, input, tier.contextTokens());
            if (w == null) {
                log(UNSURE_REPLY);
                return;
            }
            Path file = new Filler().exportText(w.title(), w.text());
            log(w.text() + (file != null ? "\n\nSačuvano u Word: " + file : ""));
        } catch (IOException | RuntimeException e) {
            log(utils.AppLog.warning(tier.displayName() + " nije napisao tekst", e));
        }
    }

    // Slozen zahtev: koraci koje predlozi MEGA, svaki obradjen kao poseban zahtev (Zorka, pa Qwen pomocnik); false kad je
    // zahtev ipak samo jedan korak - tada ide obicnim putem
    private boolean runPlan(String input) {
        List<String> steps;
        try {
            progress.phase(activeTier.displayName() + " deli zahtev na korake…");
            steps = megaAssistant.plan(currentDocument, input);
        } catch (IOException | RuntimeException e) {
            log(utils.AppLog.warning(activeTier.displayName() + " nije razložio zahtev", e));
            return false;
        }
        if (steps.size() < 2) {
            return false;
        }
        utils.AppLog.info(activeTier.displayName() + " koraci: " + steps);
        inPlan = true;
        try {
            for (int i = 0; i < steps.size(); i++) {
                String step = steps.get(i);
                progress.step("Korak " + (i + 1) + ": " + step, i, steps.size());
                qwenStage = 0;
                qwenOriginal = step;
                processPrompt(step);
            }
        } finally {
            inPlan = false;
        }
        lastActionUnsure = true;
        return true;
    }

    private void summarizeDocument() {
        llm.LlmTier tier = activeTier;
        lastActionUnsure = true;
        try {
            progress.phase(tier.displayName() + " pravi sažetak dokumenta…");
            String summary = docAssistant.summarize(currentDocument.getText(), tier.contextTokens());
            log(summary != null ? summary : UNSURE_REPLY);
            utils.AppLog.info(tier.displayName() + " sažetak dokumenta: " + (summary != null ? summary.length() + " znakova" : "nema"));
        } catch (IOException | RuntimeException e) {
            log(utils.AppLog.warning(tier.displayName() + " nije napravio sažetak", e));
        }
    }

    // Odgovor iz teksta dokumenta - prikazuje se samo odgovor; citat (recenica iz dokumenta) ide u dnevnik
    private boolean answerFromText(llm.LlmTier tier, String question) {
        try {
            progress.phase(tier.displayName() + " traži odgovor u dokumentu…");
            llm.DocumentAssistant.TextAnswer a = docAssistant.ask(currentDocument.getText(), question, tier.contextTokens());
            if (a == null) {
                return false;
            }
            lastActionUnsure = true;
            utils.AppLog.info(tier.displayName() + " odgovor iz dokumenta, citat: " + a.quote());
            log(a.answer());
            return true;
        } catch (IOException | RuntimeException e) {
            log(utils.AppLog.warning(tier.displayName() + " nije odgovorio", e));
            return false;
        }
    }

    private static boolean normalizedEquals(String a, String b) {
        java.util.function.Function<String, String> n = s -> utils.grammarUtils.normalizeForMatch(s)
                .toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        return n.apply(a).equals(n.apply(b));
    }

    // Korisnik je potvrdio ("Da") odgovor Zorke na prepis koji je dao Qwen - prepis postaje primer za Qwen
    private void rewriteVerdict(String input, boolean correct) {
        String[] p = pendingRewrite;
        if (p == null || !p[1].equals(input) || currentDocument == null) {
            return;
        }
        llm.LlmAssistant.pickTableHeaders(currentDocument, p[0]).ifPresent(h -> qwenExamples().record(h, p[0], p[2], correct));
        pendingRewrite = null;
    }

    private boolean qwenCommand(llm.LlmTier tier, String query) {
        try {
            progress.phase(tier.displayName() + " pravi komandu nad tabelom…");
            llm.LlmAssistant.Result r = llmAssistant.answer(currentDocument, query);
            if (r == null) {
                return false;
            }
            lastActionUnsure = true; // ne pita i "Da li je ovo bilo uspesno?" za nameru - Qwen ne odlucuje o nameri
            utils.AppLog.info(tier.displayName() + " tumačenje: " + r.answer().description());
            log(r.answer().text());
            utils.AppLog.info(tier.displayName() + " komanda: " + r.command());
            learning.askQwenFeedback(tier.displayName(),
                    () -> qwenExamples().record(r.headers(), query, r.command(), true),
                    () -> {
                        qwenExamples().record(r.headers(), query, r.command(), false);
                        runInBackground(() -> {
                            handleExtraction(query, false);
                        });
                    });
            return true;
        } catch (IOException | RuntimeException e) {
            log(utils.AppLog.warning(tier.displayName() + " nije odgovorio", e));
            return false;
        }
    }

    private boolean hasContextPack(DocumentData data) {
        for (TableData t : data.getTables()) {
            if (t.getHeaders() != null && !model.dataContext().activePacks(t.getHeaders()).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private String currentMenuName() {
        llm.LlmTier tier = activeTier;
        return tier != null ? tier.menuLabel() : currentModelEntry.name();
    }

    // Izbor novog modela: motor je najnovija klasicna verzija (Zorka 2.0, sa svim naucenim), a Qwen se pokrece u
    // pozadini. Kad model nije instaliran, korisnik dobija tacno sta da preuzme i gde da stavi, a izbor se vraca.
    private void selectTier(llm.LlmTier tier, ComboBox<String> menu, List<ModelArchive.ModelEntry> models) {
        if (!llmServer.available(tier)) {
            // izbor se vraca dok model ne bude preuzet; preuzimanje ga posle samo izabere i pokrene
            Platform.runLater(() -> setMenuQuietly(menu, currentMenuName()));
            offerDownload(tier, menu, models);
            return;
        }
        activeTier = null;
        switchModel(modelArchive.latest().name(), models);
        runInBackground(() -> startTier(tier, menu));
    }

    // Menja prikazanu stavku menija modela bez pokretanja izbora (listener je preskace)
    private void setMenuQuietly(ComboBox<String> menu, String value) {
        menuQuiet = true;
        try {
            menu.setValue(value);
        } finally {
            menuQuiet = false;
        }
    }

    // Faza 5: model koji nije na racunaru se preuzima iz aplikacije - llama.cpp server i Qwen model sa zvanicnih stranica,
    // uz traku napretka, nastavak posle prekida i proveru SHA-256 (llm.Downloader, llm.ModelCatalog). Pre preuzimanja
    // velikog modela proverava se racunar (llm.Hardware): kad mu odgovara manji model, korisnik to dobija kao preporuku.
    private void offerDownload(llm.LlmTier tier, ComboBox<String> menu, List<ModelArchive.ModelEntry> models) {
        boolean needServer = !Files.isRegularFile(llmServer.executable());
        llm.ModelCatalog.Item model = llm.ModelCatalog.model(tier);
        boolean needModel = !Files.isRegularFile(llmServer.modelFile(tier));
        if (llm.LlmServer.externalServerConfigured()) {
            log(llmServer.missingDescription(tier));
            return;
        }
        long total = (needServer ? llm.ModelCatalog.LLAMA_SERVER.size() : 0) + (needModel ? model.size() : 0);
        List<String> parts = new ArrayList<>();
        if (needServer) {
            parts.add("llama.cpp server (" + llm.ModelCatalog.size(llm.ModelCatalog.LLAMA_SERVER.size()) + ", MIT licenca)");
        }
        if (needModel) {
            parts.add(model.label() + " (" + llm.ModelCatalog.size(model.size()) + ", Apache 2.0 licenca)");
        }
        Alert confirm = new Alert(AlertType.CONFIRMATION);
        confirm.initOwner(primaryStage);
        confirm.setTitle(utils.I18n.t("Preuzimanje modela"));
        confirm.setHeaderText(tier.displayName() + " još nije na ovom računaru");
        confirm.setContentText("Za " + tier.displayName() + " treba preuzeti " + llm.ModelCatalog.size(total) + ":\n• "
                + String.join("\n• ", parts) + "\n\nPreuzima se jednom, sa zvaničnih stranica (GitHub, Hugging Face), uz proveru "
                + "ispravnosti fajla. Potrebno je oko " + tier.minRamGb() + " GB RAM-a. Preuzeti sada?");
        Optional<ButtonType> answer = confirm.showAndWait();
        if (answer.isEmpty() || answer.get() != ButtonType.OK) {
            return;
        }
        java.util.concurrent.atomic.AtomicBoolean cancel = new java.util.concurrent.atomic.AtomicBoolean();
        Label status = assistantText("Pripremam preuzimanje…");
        javafx.scene.control.ProgressBar bar = new javafx.scene.control.ProgressBar(0);
        bar.setPrefWidth(320);
        Button stop = new Button("Otkaži");
        stop.setOnAction(e -> {
            cancel.set(true);
            stop.setDisable(true);
        });
        VBox card = new VBox(8, status, bar, stop);
        card.setFillWidth(false);
        addAssistantCard(card);
        activeTier = null;
        switchModel(modelArchive.latest().name(), models);
        runInBackground(() -> {
            try {
                llm.Downloader dl = new llm.Downloader();
                long[] lastUi = {0};
                llm.Downloader.Progress progress = (done, all) -> {
                    long now = System.nanoTime();
                    if (now - lastUi[0] > 200_000_000L || done == all) {
                        lastUi[0] = now;
                        double frac = all == 0 ? 0 : (double) done / all;
                        String txt = llm.ModelCatalog.size(done) + " od " + llm.ModelCatalog.size(all)
                                + String.format(Locale.ROOT, " (%.0f%%)", frac * 100);
                        Platform.runLater(() -> {
                            bar.setProgress(frac);
                            status.setText(status.getText().replaceFirst(" - \\d.*$", "") + " - " + txt);
                        });
                        // linija napretka: procenat u hiljaditim delovima (tacno i za fajlove od vise GB)
                        AppWindow.this.progress.percent("Preuzimam " + tier.displayName() + " (" + llm.ModelCatalog.size(done) + " od "
                                + llm.ModelCatalog.size(all) + ")", frac);
                    }
                };
                java.util.function.Consumer<String> say = s -> Platform.runLater(() -> {
                    status.setText(s);
                    bar.setProgress(0);
                });
                if (needServer) {
                    say.accept("Preuzimam " + llm.ModelCatalog.LLAMA_SERVER.label() + "…");
                    dl.install(llmServer, tier, progress, cancel, say, false);
                }
                // racunar: kad mu odgovara manji model, pita se pre velikog preuzimanja
                llm.Hardware.Info hw = llm.Hardware.detect(llmServer);
                llm.LlmTier recommended = llm.Hardware.recommend(hw);
                utils.AppLog.info("Računar: " + llm.Hardware.describe(hw) + " -> preporuka " + recommended);
                if (needModel && recommended != null && recommended.ordinal() < tier.ordinal()) {
                    boolean go = onFx(() -> {
                        Alert warn = new Alert(AlertType.CONFIRMATION);
                        warn.initOwner(primaryStage);
                        warn.setTitle(utils.I18n.t("Preporuka za ovaj računar"));
                        warn.setHeaderText("Za ovaj računar preporučujem " + recommended.displayName());
                        warn.setContentText("Računar: " + llm.Hardware.describe(hw) + ".\n" + tier.displayName()
                                + " bez dovoljno jake grafičke kartice radi i desetinama puta sporije (odgovor i do minut). "
                                + "Ipak preuzeti " + tier.displayName() + "?");
                        Optional<ButtonType> a = warn.showAndWait();
                        return a.isPresent() && a.get() == ButtonType.OK;
                    });
                    if (!go) {
                        Platform.runLater(() -> card.getChildren().setAll(assistantText("Preuzimanje nije pokrenuto - preporučeni model za "
                                + "ovaj računar je " + recommended.displayName() + " (izaberi ga u meniju modela).")));
                        return;
                    }
                }
                dl.install(llmServer, tier, progress, cancel, say, true);
                Platform.runLater(() -> card.getChildren().setAll(assistantText("Preuzeto i provereno: " + tier.displayName() + ".")));
                startTier(tier, menu);
                if (activeTier == tier) {
                    ui(() -> setMenuQuietly(menu, tier.menuLabel()));
                }
            } catch (java.util.concurrent.CancellationException e) {
                Platform.runLater(() -> card.getChildren().setAll(assistantText("Preuzimanje je otkazano - sledeći put se nastavlja od istog mesta.")));
            } catch (IOException | RuntimeException e) {
                Platform.runLater(() -> card.getChildren().setAll(assistantText(utils.AppLog.userMessage("preuzimanju modela " + tier.displayName(), e))));
            }
        });
    }

    // Pokrece Qwen server za model koji je na racunaru (na pozadinskoj niti)
    private void startTier(llm.LlmTier tier, ComboBox<String> menu) {
            log("Pokrećem " + tier.displayName() + " (" + tier.baseModel() + ") - prvo učitavanje može da traje i minut…");
            try {
                progress.phase("Pokrećem " + tier.displayName() + "…");
                llmServer.start(tier);
                progress.phase("Merim brzinu modela " + tier.displayName() + "…");
                activeTier = tier;
                log(tier.displayName() + " je spreman. Pitanja koja Zorka 2.0 ne razume dobija Qwen model, a računa i dalje Papirco - tačno.");
                // bez graficke kartice veliki model je desetinama puta sporiji (izmereno: MEGA ~3,7 tok/s na procesoru)
                Double speed = llmServer.measureSpeed();
                utils.AppLog.info(tier.displayName() + " brzina: " + (speed == null ? "nepoznata" : String.format(Locale.ROOT, "%.1f tok/s", speed)));
                if (speed != null && speed < 8 && tier != llm.LlmTier.HUGO_MINI) {
                    log("Napomena: " + tier.displayName() + " radi bez grafičke kartice (oko " + Math.round(speed)
                            + " reči u sekundi), pa će odgovori kasniti i do minut. Za brži rad izaberi "
                            + (tier == llm.LlmTier.ZORKA_MEGA ? "Zorku 3.0 ili Hugo mini." : "Hugo mini."));
                }
            } catch (IOException e) {
                log(utils.AppLog.userMessage("pokretanju modela " + tier.displayName(), e));
                ui(() -> setMenuQuietly(menu, currentModelEntry.name()));
            }
    }

    // Gasi Qwen server (u pozadini - gasenje ume da potraje par sekundi)
    private void stopLlm() {
        activeTier = null;
        Thread t = new Thread(llmServer::stop, "papirco-llm-stop");
        t.setDaemon(true);
        t.start();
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
            replyUnsure(input);
            return;
        }

        Map<String, String> results = extractor.process(currentDocument, input);
        // nista nije pronadjeno za popunjavanje - uz novi model zahtev dobija Qwen (prepis za Zorku); kad i on kaze da zahtev
        // nema veze sa podacima ("napravi mi kafu"), odgovor je "Nisam siguran..." umesto "obrazac nije napravljen"
        if (activeTier != null && results.values().stream().allMatch(v -> v == null || v.isBlank())) {
            replyUnsure(input);
            return;
        }
        try {
            Path folder = new Filler().fill(results, exportSubject(input));
            // jedna konacna poruka: "Pronađeno: 3 reda; Popunjeno, sačuvano u: ..."
            boolean nothing = results.values().stream().allMatch(v -> v == null || v.isBlank());
            log(folder == null || nothing ? "Ništa nije pronađeno - obrazac nije napravljen."
                    : "Pronađeno: " + foundRows(AnswerText.rowCount(results)) + "; Popunjeno, sačuvano u: " + folder);
        } catch (IOException e) {
            log(utils.AppLog.userMessage("upisu na Desktop", e));
        }
    }
    // "1 red", "3 reda", "12 redova"
    private static String foundRows(int n) {
        return String.format(Locale.ROOT, "%,d", n).replace(',', '.') + " " + AnswerText.rows(n);
    }

    private static String foundPersons(int n) {
        return String.format(Locale.ROOT, "%,d", n).replace(',', '.') + " " + AnswerText.persons(n);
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
            log(utils.AppLog.userMessage("upisu Excel fajla", e));
        }
        return true;
    }

    // Za EXTRACT_INFORMATION prvo proverava da li recenica zapravo daje NOVE podatke za ucitanu Excel tabelu
    // (npr. "Marko Markovic je iz Beograda") - ako da, odmah popuni/doda red i sacuva novi fajl na Desktop,
    // bez daljih pitanja (klasifikacija namere je cesto nesigurna za ovakve izjave, pa se pokusava u oba
    // slucaja). Inace pita korisnika da li zeli rezultat pretrage u cetu ili kao novi Excel fajl (samo sa
    // kolonama koje su stvarno koriscene u upitu, ne cela originalna tabela).
    private void handleExtraction(String input) {
        handleExtraction(input, true);
    }

    // allowQwen=false: odgovor Zorke 2.0 posle "Ne" na odgovor Qwen-a
    private void handleExtraction(String input, boolean allowQwen) {
        // Ako prompt IZRICITO kaze odrediste ("... u excel", "... u word"), to je nedvosmislen znak da je
        // ovo IZVOZ pretrage, ne nova izjava o podacima - "opipavanje" da li recenica daje NOVE podatke
        // (fillExcelData) ima smisla SAMO kad odrediste NIJE receno (npr. "Marko Markovic je iz Beograda"
        // bez "u excel"/"u word" je stvarno dvosmisleno). Bez ove provere, "Izdvoj sve iz Beograda u Excel"
        // bi pogresno protumacio "Beograda"/"Excel" kao vrednosti NOVOG reda umesto da izveze pretragu.
        // Agregatna rec ("prosek", "zbir", "najveca"...) je isto tako nedvosmislen znak PITANJA o postojecim
        // podacima - "Prosek plata iz Beograda" NE sme da se protumaci kao nova izjava (dodavanje reda), isto
        // kao ni recenica sa izricitim odredistem
        boolean analytic = modelAtLeast(1, 9) && model.isAnalyticQuery(currentDocument, input);
        boolean unambiguousQuery = hasDestinationPhrase(input) || model.hasAggregateWord(input) || analytic
                || PromptRouter.startsWithInfoVerb(input) || router.isPlainQuestion(input);
        if (!unambiguousQuery && attachedDocuments.size() <= 1 && isExcelType(currentDocumentType) && fillExcelData(input)) {
            return;
        }

        // Odredište rezultata kaze sam prompt ("... u excel", "... u word", "... u cetu"); bez njega ide u cet
        PromptRouter.ResultDestination destination = PromptRouter.resultDestination(input);
        String query = destination == PromptRouter.ResultDestination.CHAT && !hasDestinationPhrase(input)
                ? input : PromptRouter.stripDestination(input);
        // Novi modeli (Faza 2): pitanje o obicnoj tabeli prvo dobija Qwen; kad on ne razume ili komanda ne odgovara
        // podacima, odgovara Zorka 2.0 kao i do sada. Tabele sa paketom konteksta (izbori) ostaju Zorki.
        if (allowQwen && destination == PromptRouter.ResultDestination.CHAT && tryQwen(query, true)) {
            return;
        }
        // Zorka 3.0, dokument bez tabela (ugovor, zapisnik...): odgovara samo Qwen iz teksta, uz proveru citata. Izmereno
        // (agent.DocEval): Zorkina pretraga teksta 29/51, Qwen sam 49/51 bez ijednog pogresnog odgovora, a Zorka posle
        // Qwen-ovog "nema u dokumentu" samo dodaje pogresne redove (46/51) - zato tada "Nisam siguran..."
        if (allowQwen && destination == PromptRouter.ResultDestination.CHAT && documentModelReady()
                && currentDocument.getTables().isEmpty()) {
            qwenStage = 2;
            if (!answerFromText(activeTier, query)) {
                lastActionUnsure = true;
                log(UNSURE_REPLY);
            }
            return;
        }
        // "Ko je pobedio na izborima?" ne pominje nijednu vrednost ni kolonu, ali analitika zna odgovor
        if (!analytic && unsureAbout(query)) {
            replyUnsure(query);
            return;
        }
        model.clearLastInterpretation();
        switch (destination) {
            case EXCEL -> exportExtractionToExcel(query);
            case WORD -> exportExtractionToWord(query);
            default -> {
                Map<String, String> results = extractor.answer(currentDocument, query);
                // "Nista nije pronadjeno" je takodje odustajanje Zorke - pitanje tada dobija Qwen (ako je izabran novi model)
                boolean nothing = results.values().stream().allMatch(v -> v == null || v.isBlank());
                if (nothing && tryQwen(query, false)) {
                    return;
                }
                logResults(results);
            }
        }
        // Tumacenje cele recenice (uslovi, opseg, agregat, kolone) - u dnevnik uvek, korisniku od Zorke 1.6
        ParsedQuery parsed = model.lastInterpretation();
        if (parsed != null) {
            lastInterpretation = parsed.withAction(null, destination.name());
            if (modelAtLeast(1, 6) && !parsed.isEmpty()) {
                utils.AppLog.info("Tumačenje: " + lastInterpretation.describe()); // u cetu samo konacan odgovor
            }
        }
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
            progress.phase("Pravim Word fajl (" + table.rows().size() + " redova)…");
            Path file = new Filler().exportWord(table.headers(), table.rows(), exportSubject(input), "izvod");
            log(file != null ? "Pronađeno: " + foundRows(table.rows().size()) + "; Sačuvano u Word: " + file : "Ništa nije pronađeno - Word fajl nije napravljen.");
        } catch (IOException e) {
            log(utils.AppLog.userMessage("upisu Word fajla", e));
        }
    }
    private void exportExtractionToExcel(String input) {
        AIModel.ExtractionTable table = extractor.processForExport(currentDocument, input);
        if (table == null || table.rows().isEmpty()) {
            log("Ništa nije pronađeno - Excel fajl nije napravljen.");
            return;
        }
        try {
            progress.phase("Pravim Excel fajl (" + table.rows().size() + " redova)…");
            Path file = new Filler().exportExcel(table.headers(), table.rows(), exportSubject(input), "izvod");
            log(file != null ? "Pronađeno: " + foundRows(table.rows().size()) + "; Sačuvano u Excel: " + file : "Ništa nije pronađeno - Excel fajl nije napravljen.");
        } catch (IOException e) {
            log(utils.AppLog.userMessage("upisu Excel fajla", e));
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
            // vrednosti koje ce biti upisane idu u dnevnik; u cetu je samo konacna poruka
            for (int i = 0; i < Math.min(resolvedFieldsList.size(), 3); i++) {
                utils.AppLog.info("Popunjavanje " + (i + 1) + ": " + resolvedFieldsList.get(i));
            }
            // Veliki broj fajlova odjednom ("za sve") trazi potvrdu - inace jedan nespretan prompt zatrpa Desktop
            if (resolvedFieldsList.size() > MAX_FORMS_WITHOUT_CONFIRM) {
                int count = resolvedFieldsList.size();
                boolean proceed = onFx(() -> {
                    Alert confirm = new Alert(AlertType.CONFIRMATION);
                    confirm.setTitle(utils.I18n.t("Potvrda"));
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
                    .filter(f -> !Filler.isIssueDateLabel(f)) // datum izdavanja se popunjava danasnjim datumom
                    .toList();
            boolean isPdf = currentFormPath.toLowerCase(Locale.ROOT).endsWith(".pdf");
            Filler filler = new Filler().withProgress((done, all) -> progress.step("Popunjavam obrasce", done, all));
            Path folder = isPdf
                    ? filler.fillPdfFormForAll(currentFormPath, resolvedFieldsList)
                    : filler.fillDocxTemplateForAll(currentFormPath, resolvedFieldsList);
            // jedna konacna poruka: "Pronađeno: 3 osobe; Popunjeno, sačuvano u: ..." (+ polja koja su ostala prazna)
            String empty = !resolvedFieldsList.isEmpty() && !skippedFields.isEmpty()
                    ? " (prazna polja: " + String.join(", ", skippedFields.stream().limit(8).toList())
                    + (skippedFields.size() > 8 ? ", …" : "") + ")" : "";
            log(folder != null ? "Pronađeno: " + foundPersons(resolvedFieldsList.size()) + "; Popunjeno, sačuvano u: " + folder + empty
                    : "Nijedno polje šablona nije moglo da se popuni.");
        } catch (IOException e) {
            log(utils.AppLog.userMessage("popunjavanju sablona", e));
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
            log(utils.AppLog.userMessage("učenju", e));
        }
    }

    // Pita korisnika da potvrdi zamenu vec postojeceg aliasa novom vrednoscu - bez ovoga bi '/nauci' necujno
    // pregazio prethodno naucen alias, bez ikakvog traga da je staro znacenje izgubljeno
    private boolean confirmAliasOverwrite(String alias, String existing, String newValue) {
        return onFx(() -> {
            Alert alert = new Alert(AlertType.CONFIRMATION);
            alert.setTitle(utils.I18n.t("Zamena aliasa"));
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

    // U cetu samo konacan odgovor ("Pronađeno: 5 osoba", "Ukupno Plata (Sektor = Logistika): 911.000"...), bez spiska
    // redova i entiteta - vidi AnswerText; ceo spisak ide u Excel/Word ("... u excel")
    private void logResults(Map<String, String> results) {
        log(AnswerText.summarize(results));
    }

    private void saveModelQuietly() {
        try {
            model.save(modelArchive.saveTarget(currentModelEntry).toString());
        } catch (IOException e) {
            log(utils.AppLog.warning("model nije sačuvan", e));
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
            learning.syncWithLearningLog();
        } catch (Exception e) {
            log(utils.AppLog.userMessage("učitavanju modela \"" + name + "\"", e));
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
        progress.start("Radim…");
        worker.submit(() -> {
            try {
                task.run();
            } catch (Throwable t) {
                log(utils.AppLog.userMessage("obradi zahteva", t));
            } finally {
                progress.finish();
                ui(() -> setBusy(false));
            }
        });
        return true;
    }

    private void setBusy(boolean value) {
        busy = value;
        if (sendButton != null) {
            sendButton.setDisable(value);
            sendButton.setText(sendText(value));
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
                // ostecen ili tudj fajl modela (vidi ModelFile) - pravi se nov model, a razlog ostaje u dnevniku
                utils.AppLog.error("Model " + modelFile + " nije učitan, pravi se nov", e);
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
            Learner.rebuildIntent(model, LearningController.safeLessons());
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
