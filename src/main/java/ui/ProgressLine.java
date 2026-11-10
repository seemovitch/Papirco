package ui;

//Linija napretka iznad polja za prompt: dok Papirco radi, pokazuje STA radi i KOLIKO je gotovo -
//  "Popunjavam obrasce · 12/40 · 30% · 0:14 · još oko 0:32"   (posao sa poznatim brojem koraka: traka i procenat)
//  "Zorka 3.0 pravi sažetak dokumenta… · 0:07"                (posao bez broja koraka: traka koja se pomera)
//Sakrivena kad Papirco ne radi. Sve metode smeju da se pozivaju sa bilo koje niti.
//made by: @seemovitch

import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.util.Duration;
import utils.I18n;

final class ProgressLine extends HBox {

    private final Label task = new Label();
    private final ProgressBar bar = new ProgressBar(ProgressBar.INDETERMINATE_PROGRESS);
    private final Label counts = new Label();
    private final Label time = new Label();
    private final Timeline clock = new Timeline(new KeyFrame(Duration.seconds(1), e -> tick()));
    private long startedNanos;
    private long stepStartedNanos;
    private int done = -1;
    private int total = -1;
    private boolean percentOnly;

    ProgressLine() {
        super(10);
        getStyleClass().add("progress-line");
        setAlignment(Pos.CENTER_LEFT);
        task.getStyleClass().add("progress-task");
        task.setMinWidth(Region.USE_PREF_SIZE);
        task.setMaxWidth(520);
        counts.getStyleClass().add("progress-counts");
        time.getStyleClass().add("progress-time");
        bar.getStyleClass().add("progress-bar-line");
        bar.setPrefWidth(220);
        bar.setMaxHeight(6);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        getChildren().addAll(task, bar, counts, spacer, time);
        clock.setCycleCount(Timeline.INDEFINITE);
        setVisible(false);
        setManaged(false);
    }

    // Pocetak posla (traka bez procenta dok ne stigne prvi korak)
    void start(String what) {
        fx(() -> {
            startedNanos = System.nanoTime();
            stepStartedNanos = startedNanos;
            done = -1;
            percentOnly = false;
            total = -1;
            show(what);
            clock.playFromStart();
        });
    }

    // Nova faza istog posla, bez broja koraka ("Qwen prepisuje zahtev…")
    void phase(String what) {
        fx(() -> {
            ensureRunning();
            done = -1;
            percentOnly = false;
            total = -1;
            stepStartedNanos = System.nanoTime();
            show(what);
        });
    }

    // Korak posla sa poznatim brojem koraka ("Popunjavam obrasce", 12, 40)
    void step(String what, int doneSteps, int totalSteps) {
        fx(() -> {
            ensureRunning();
            if (totalSteps != total || doneSteps < done) {
                stepStartedNanos = System.nanoTime(); // nova serija koraka - procena preostalog vremena od nule
            }
            done = Math.max(0, doneSteps);
            percentOnly = false;
            total = Math.max(1, totalSteps);
            show(what);
        });
    }

    // Posao meren procentom, ne komadima (preuzimanje): samo "44%"
    void percent(String what, double fraction) {
        fx(() -> {
            ensureRunning();
            int permille = (int) Math.round(Math.max(0, Math.min(1, fraction)) * 1000);
            if (total != 1000 || permille < done) {
                stepStartedNanos = System.nanoTime();
            }
            done = permille;
            total = 1000;
            percentOnly = true;
            show(what);
        });
    }

    // Posao je gotov - linija se sakriva
    void finish() {
        fx(() -> {
            clock.stop();
            setVisible(false);
            setManaged(false);
        });
    }

    private void ensureRunning() {
        if (!isVisible()) {
            startedNanos = System.nanoTime();
            stepStartedNanos = startedNanos;
            clock.playFromStart();
        }
    }

    private void show(String what) {
        task.setText(I18n.t(what));
        setVisible(true);
        setManaged(true);
        if (total > 0) {
            bar.setProgress((double) done / total);
            long pct = Math.round(100.0 * done / total);
            counts.setText(percentOnly ? pct + "%" : done + "/" + total + " · " + pct + "%");
        } else {
            bar.setProgress(ProgressBar.INDETERMINATE_PROGRESS);
            counts.setText("");
        }
        tick();
    }

    private void tick() {
        long now = System.nanoTime();
        String elapsed = clock((now - startedNanos) / 1_000_000_000L);
        String left = "";
        if (total > 0 && done > 0 && done < total) {
            double perStep = (now - stepStartedNanos) / 1e9 / done;
            String rest = clock(Math.round(perStep * (total - done)));
            left = " · " + (I18n.english() ? "about " + rest + " left" : "još oko " + rest);
        }
        time.setText(elapsed + left);
    }

    static String clock(long seconds) {
        return seconds >= 3600 ? String.format("%d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
                : String.format("%d:%02d", seconds / 60, seconds % 60);
    }

    private static void fx(Runnable r) {
        if (Platform.isFxApplicationThread()) {
            r.run();
        } else {
            Platform.runLater(r);
        }
    }
}
