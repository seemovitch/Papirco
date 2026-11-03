package ui;

import agent.AIModel;
import agent.AIModel.TrainingExample;
import agent.ColumnSense;
import agent.DataContext;
import agent.IntentClassifier.Intent;
import agent.Learner;
import agent.LearningLog;
import agent.ParsedQuery;
import agent.WordVectors;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

// Ucenje iz povratne informacije (Zorka 1.6+): kartica "Da li je ovo bilo uspesno odradjeno?" / "Nije dobro?", dnevnik
// ucenja, regresioni test pre svake lekcije i komande /provera, /nauceno, /zaboravi. Izdvojeno iz AppWindow (Faza 3) -
// sa prozorom komunicira samo preko Host interfejsa (model, ispis u cet, cuvanje modela...).
final class LearningController {

    // Sta kontroleru treba od prozora - prozor ga daje kao adapter, pa njegove metode ostaju privatne
    interface Host {
        AIModel model();

        String modelName();

        boolean modelAtLeast(int major, int minor);

        ParsedQuery lastInterpretation();

        void log(String text);

        Label assistantText(String text);

        void addAssistantCard(Node content);

        void scrollChatToBottom();

        boolean refuseWhileBusy();

        void saveModelQuietly();

        // Novi model (Qwen) koji moze da ponudi drugo tumacenje kad je odgovor Zorke netacan; null kad nije izabran
        default String alternativeModel() {
            return null;
        }

        default void askAlternative(String input) {
        }

        // Korisnikova ocena odgovora (Da = true, Ne ili "Nije dobro?" = false) - prozor je koristi za prepise od Qwen-a
        default void verdict(String input, boolean correct) {
        }
    }

    private final Host host;

    LearningController(Host host) {
        this.host = host;
    }

    // stari zapis povratnih informacija (pre dnevnika ucenja) - samo se jednom uveze u LEARNING_LOG
    private static final Path FEEDBACK_FILE = utils.AppPaths.of("feedback.tsv");

    // Dnevnik ucenja (vidi agent.LearningLog): svaka povratna informacija, sa tumacenjem upita i statusom lekcije - model
    // namere se iz njega moze napraviti iznova (korpus + aktivne lekcije), pa ucenje prezivi novu verziju korpusa
    private static final LearningLog LEARNING_LOG = new LearningLog(utils.AppPaths.of("learning-log.tsv"));

    // ---- Povratna informacija: "Da li je ovo bilo uspesno odradjeno?" -------------------------------------------------
    // Posle svake obrade prompta asistent pita da li je uspelo. "Da" pojacava nameru (model uci taj primer); "Ne" pita
    // zasto - "Pogresno popunjeno" uci nameru koju korisnik izabere, ostali razlozi (i tekst kod "Drugo") se samo
    // beleze. Sve ide u dnevnik ucenja (vidi agent.LearningLog): vreme, model, upit, tumacenje, namera, odgovor, razlog.
    // Od Zorke 1.6 lekcija prolazi regresioni test (agent.Learner.tryLearn) pre nego sto je model nauci.
    void askFeedback(String input, Intent intent) {
        // tumacenje se uzima ODMAH (na niti koja je obradila prompt), pre nego sto sledeci prompt postavi svoje
        String interpretation = describeForLog(intent);
        // Zorka 1.7: pita samo kad je model nesiguran (vidi Learner.needsConfirmation); inace nudi samo "Nije dobro?"
        boolean ask = !host.modelAtLeast(1, 7) || Learner.needsConfirmation(host.model(), input, intent);
        if (!Platform.isFxApplicationThread()) {
            Platform.runLater(() -> askFeedback(input, intent, interpretation, ask));
            return;
        }
        askFeedback(input, intent, interpretation, ask);
    }

    // Odgovor novog modela (Qwen, vidi paket llm): "Da" cuva pitanje i komandu kao primer koji ce model ubuduce videti,
    // "Ne" brise taj primer i trazi odgovor od Zorke 2.0. Ne dira model namere (Qwen ne odlucuje o nameri).
    void askQwenFeedback(String modelName, Runnable onCorrect, Runnable onWrong) {
        if (!Platform.isFxApplicationThread()) {
            Platform.runLater(() -> askQwenFeedback(modelName, onCorrect, onWrong));
            return;
        }
        Label question = host.assistantText("Da li je odgovor tačan?");
        Button yes = feedbackButton("Da");
        Button no = feedbackButton("Ne");
        VBox box = new VBox(10, question, new HBox(8, yes, no));
        yes.setOnAction(e -> {
            onCorrect.run();
            box.getChildren().setAll(host.assistantText("Hvala - " + modelName + " će ovaj primer koristiti ubuduće."));
        });
        no.setOnAction(e -> {
            if (host.refuseWhileBusy()) {
                return;
            }
            box.getChildren().setAll(host.assistantText("Zapamćeno - " + modelName + " ovaj primer više neće koristiti."));
            onWrong.run();
        });
        host.addAssistantCard(box);
    }

    private String describeForLog(Intent intent) {
        ParsedQuery parsed = host.lastInterpretation();
        return parsed == null ? intent.name() : parsed.withAction(intent, parsed.destination()).toLogString();
    }

    private void askFeedback(String input, Intent intent, String interpretation, boolean ask) {
        if (!ask) {
            // siguran odgovor: nema pitanja ni "Da" (model to vec zna), ali greska i dalje moze da se ispravi
            Button wrong = feedbackButton("Nije dobro?");
            VBox box = new VBox(10, wrong);
            box.setFillWidth(false);
            wrong.setOnAction(e -> {
                host.verdict(input, false);
                askWhyFailed(box, input, intent, interpretation);
            });
            host.addAssistantCard(box);
            return;
        }
        Label question = host.assistantText("Da li je ovo bilo uspešno odrađeno?");
        Button yes = feedbackButton("Da");
        Button no = feedbackButton("Ne");
        VBox box = new VBox(10, question, new HBox(8, yes, no));

        yes.setOnAction(e -> {
            // model se ne dotrenirava dok ga pozadinska nit koristi
            if (host.refuseWhileBusy()) {
                return;
            }
            host.verdict(input, true);
            String result = learnLesson(input, intent, "DA", null, "", interpretation);
            box.getChildren().setAll(host.assistantText(result != null ? result : "Hvala - zapamćeno je da je ovo bilo tačno."));
        });
        no.setOnAction(e -> {
            host.verdict(input, false);
            askWhyFailed(box, input, intent, interpretation);
        });
        host.addAssistantCard(box);
    }

    // Uci nameru (potvrdjenu ili ispravljenu) i upisuje je u dnevnik. Zorka 1.6+: lekcija se prvo isproba na kopiji
    // modela (ponovljena dok model ne odgovori tacno na taj upit, vidi Learner.teach) - ako bi model posle nje bio losiji
    // na regresionom skupu (zlatni skup + ranije potvrdjeni upiti), ne uci se. Vraca objasnjenje kad lekcija nije naucena
    // ili nije dovoljna; null znaci da je naucena i da model sada tako odgovara.
    private String learnLesson(String input, Intent predicted, String verdict, Intent correct, String reason, String interpretation) {
        TrainingExample lesson = new TrainingExample(input, correct != null ? correct : predicted);
        LearningLog.Status status = LearningLog.Status.AKTIVNO;
        String refusal = null;
        if (host.modelAtLeast(1, 6)) {
            Learner.Decision decision = Learner.tryLearn(host.model(), lesson, Learner.regressionSet(safeLessons()));
            if (!decision.accepted()) {
                status = LearningLog.Status.ODBIJENO;
                refusal = "Ovo nisam naučio: model bi posle toga pogrešio na " + decision.broken().size()
                        + " ranije tačnih primera (tačnost " + decision.before().percent() + " → " + decision.after().percent() + ")"
                        + decision.broken().stream().limit(3).map(m -> "\n  • \"" + m.text() + "\" bi postalo " + m.actual())
                        .collect(Collectors.joining())
                        + "\nAko je ipak tako, ispravi i te primere, ili koristi /zaboravi da obrišeš stariju lekciju.";
            } else if (!decision.effective()) {
                refusal = "Zabeleženo, ali ni posle " + decision.repeats() + " ponavljanja ovaj upit još ne tumačim kao "
                        + lesson.intent() + (host.model().hasAggregateWord(input)
                        ? " - nadjačava ga pravilo agregatne reči (prosek/zbir/najveći...)."
                        : " - ostatak korpusa i dalje jače vuče na drugu stranu; još nekoliko sličnih ispravki će pomoći.");
            }
        }
        recordFeedback(input, predicted, verdict, reason, correct, interpretation, status);
        if (status == LearningLog.Status.AKTIVNO) {
            // model namere = ugradjeni korpus + lekcije iz dnevnika, tacno tim redom (isto kao posle /zaboravi ili pri
            // pokretanju) - lekcija koja zamenjuje raniju odluku o istom upitu tako ne ostavlja trag stare odluke
            Learner.rebuildIntent(host.model(), safeLessons());
            host.saveModelQuietly();
        }
        return refusal;
    }

    // Model sacuvan pre poslednje izmene dnevnika (ili pre dnevnika uopste) se pravi iznova iz korpusa + lekcija
    void syncWithLearningLog() {
        List<TrainingExample> lessons = safeLessons();
        if (!java.util.Objects.equals(Learner.signature(lessons), host.model().getLessonsSignature())) {
            Learner.rebuildIntent(host.model(), lessons);
            host.saveModelQuietly();
        }
    }

    // Lekcije iz dnevnika; neispravan/nedostupan dnevnik ne sme da obori rad - tada se uci bez njih
    static List<TrainingExample> safeLessons() {
        try {
            return LEARNING_LOG.lessons();
        } catch (RuntimeException e) {
            return List.of();
        }
    }

    void importLegacyFeedback() {
        try {
            LEARNING_LOG.importLegacyFeedback(FEEDBACK_FILE);
        } catch (IOException | RuntimeException e) {
            // stari feedback.tsv ostaje netaknut; dnevnik krece prazan
        }
    }

    private void askWhyFailed(VBox box, String input, Intent intent, String interpretation) {
        Label question = host.assistantText("Šta nije u redu?");
        Button wrongData = feedbackButton("Podaci nisu ispravno uneseni");
        Button wrongFill = feedbackButton("Pogrešno popunjeno");
        Button other = feedbackButton("Drugo");
        VBox options = new VBox(6, wrongData, wrongFill, other);
        String alternative = host.alternativeModel();
        if (alternative != null) {
            // Zorka je odgovorila pogresno (npr. "bg" nije prepoznat kao Beograd) - isto pitanje dobija Qwen
            Button ask = feedbackButton("Netačan odgovor - pitaj " + alternative);
            options.getChildren().add(0, ask);
            ask.setOnAction(e -> {
                if (host.refuseWhileBusy()) {
                    return;
                }
                finishFeedback(box, input, intent, "Netačan odgovor", "pitan " + alternative, null, interpretation);
                host.askAlternative(input);
            });
        }
        options.setFillWidth(false);
        box.getChildren().setAll(question, options);
        host.scrollChatToBottom();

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
            host.scrollChatToBottom();
            Platform.runLater(reason::requestFocus);
        });
    }

    // Sa 4 moguce namere "pogresno" ne znaci vise automatski "suprotno od FILL_FORM/EXTRACT_INFORMATION" - korisnik
    // bira koja je namera zapravo bila u pitanju, i TA se uci (model.train), ne pogadjanje
    private void askCorrectIntent(VBox box, String input, Intent wrongIntent, String interpretation) {
        Label question = host.assistantText("Šta je ovo trebalo da bude?");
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
        host.scrollChatToBottom();
    }

    private String intentLabel(Intent intent) {
        return LearningLog.intentLabel(intent);
    }

    private void finishFeedback(VBox box, String input, Intent intent, String reasonType, String detail, Intent correctIntent,
                                String interpretation) {
        if (correctIntent != null && host.refuseWhileBusy()) {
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
        box.getChildren().setAll(host.assistantText("Hvala na odgovoru. " + learned));
    }

    private void recordFeedback(String input, Intent intent, String verdict, String reason, Intent correct,
                                String interpretation, LearningLog.Status status) {
        try {
            LEARNING_LOG.append(host.modelName(), input, intent, verdict, correct, reason, interpretation, status);
        } catch (IOException | RuntimeException e) {
            host.log("Upozorenje: povratna informacija nije zabeležena (" + e.getMessage() + ")");
        }
    }

    private Button feedbackButton(String text) {
        Button b = new Button(text);
        b.getStyleClass().add("feedback-button");
        return b;
    }

    // ---- Komande dnevnika ucenja (Zorka 1.6): /provera, /nauceno, /zaboravi <tekst> ----------------------------------
    boolean handleLearningCommand(String input) {
        String lower = input.toLowerCase(Locale.ROOT);
        boolean check = lower.equals("/provera");
        boolean list = lower.equals("/nauceno");
        boolean forget = lower.equals("/zaboravi") || lower.startsWith("/zaboravi ");
        if (!check && !list && !forget) {
            return false;
        }
        if (!host.modelAtLeast(1, 6)) {
            host.log("Ova komanda radi u modelu \"Zorka 1.6\" ili novijem - izaberi ga u meniju modela dole levo.");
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
        Learner.Report golden = Learner.evaluate(host.model(), Learner.goldenSet());
        Learner.Report learned = Learner.evaluate(host.model(), lessons);
        StringBuilder sb = new StringBuilder("Provera modela \"" + host.modelName() + "\":\n");
        sb.append("  • zlatni skup (upiti koje nisam video u treningu): ").append(golden.correct()).append("/")
                .append(golden.total()).append(" (").append(golden.percent()).append(")\n");
        sb.append("  • tvoje lekcije iz dnevnika: ").append(learned.correct()).append("/").append(learned.total())
                .append(" (").append(learned.percent()).append(")\n");
        Learner.EntityReport entities = Learner.evaluateEntities(host.model(), Learner.goldenEntitySet());
        sb.append("  • prepoznavanje imena i mesta (zlatni skup): ").append(entities.summary());
        if (host.model().getFeatureSet() != 0) {
            sb.append("\n  • obeležja: parovi reči, koreni reči, završeci reči (Zorka 1.7)");
        }
        WordVectors vectors = WordVectors.bundled();
        if ((host.model().getFeatureSet() & AIModel.SEMANTIC_VECTORS) != 0 && vectors != null) {
            sb.append("\n  • vektori reči (Zorka 1.8): ").append(vectors.vocabularySize()).append(" reči, ")
                    .append(vectors.dimension()).append(" dimenzija, naučeni samo iz teksta projekta");
        }
        if ((host.model().getFeatureSet() & AIModel.ANALYTICS) != 0) {
            sb.append("\n  • analitika i kontekst (Zorka 1.9): ugrađeni paketi konteksta ").append(DataContext.BUNDLED_PACKS)
                    .append(", naučeno u razgovoru: ").append(host.model().dataContext().learned().size()).append(" (kontekst.tsv)");
        }
        if ((host.model().getFeatureSet() & AIModel.AUTO_CONTEXT) != 0) {
            sb.append("\n  • značenje kolona iz naziva i vrednosti (Zorka 2.0): opšti rečnik ")
                    .append(ColumnSense.lexiconSize()).append(" pravila (context/znacenja.tsv), za svaku tabelu bez paketa konteksta");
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
        host.log(sb.toString());
    }

    private void showLessons() {
        List<LearningLog.Entry> active;
        try {
            active = LEARNING_LOG.entries().stream().filter(LearningLog.Entry::isActiveLesson).toList();
        } catch (RuntimeException e) {
            host.log("Dnevnik učenja nije moguće pročitati (" + e.getMessage() + ")");
            return;
        }
        // Zorka 1.7: reci koje je asistent sam pokupio, a jos nisu dovoljno puta vidjene da postanu entitet
        StringBuilder pending = new StringBuilder();
        host.model().getPendingEntities().forEach((word, seen) -> pending.append(pending.length() == 0 ? "" : ", ")
                .append(word).append(" (").append(seen).append("/").append(AIModel.QUARANTINE_SIGHTINGS).append(")"));
        String pendingLine = pending.length() == 0 ? "" : "\nNa čekanju (postaju imena/mesta posle "
                + AIModel.QUARANTINE_SIGHTINGS + " viđenja): " + pending;
        if (active.isEmpty()) {
            host.log("Još nisam ništa naučio iz tvojih odgovora (dnevnik: " + LEARNING_LOG.file().toAbsolutePath() + ")." + pendingLine);
            return;
        }
        StringBuilder sb = new StringBuilder("Naučene lekcije (" + active.size() + "), poslednje prve:");
        for (int i = active.size() - 1; i >= Math.max(0, active.size() - 15); i--) {
            LearningLog.Entry e = active.get(i);
            sb.append("\n  • \"").append(e.prompt()).append("\" → ").append(e.lessonIntent());
        }
        sb.append(pendingLine);
        sb.append("\nCeo dnevnik: ").append(LEARNING_LOG.file().toAbsolutePath()).append("  ·  /zaboravi <deo upita> briše lekciju");
        host.log(sb.toString());
    }

    // Zaboravlja lekcije ciji upit sadrzi tekst, pa model namere pravi iznova (korpus + preostale lekcije)
    private void forgetLessons(String text) {
        if (text.isBlank()) {
            host.log("Napiši šta da zaboravim:  /zaboravi <deo upita>   (lista: /nauceno)");
            return;
        }
        List<LearningLog.Entry> forgotten;
        try {
            forgotten = LEARNING_LOG.forget(text);
        } catch (IOException | RuntimeException e) {
            host.log("Dnevnik učenja nije moguće izmeniti (" + e.getMessage() + ")");
            return;
        }
        if (forgotten.isEmpty()) {
            host.log("Nema naučene lekcije koja sadrži \"" + text + "\" (lista: /nauceno).");
            return;
        }
        Learner.rebuildIntent(host.model(), safeLessons());
        host.saveModelQuietly();
        StringBuilder sb = new StringBuilder("Zaboravljeno (" + forgotten.size() + "):");
        forgotten.stream().limit(10).forEach(e -> sb.append("\n  • \"").append(e.prompt()).append("\" → ").append(e.lessonIntent()));
        sb.append("\nModel je ponovo napravljen od ugrađenog korpusa i preostalih lekcija.");
        host.log(sb.toString());
    }
}
