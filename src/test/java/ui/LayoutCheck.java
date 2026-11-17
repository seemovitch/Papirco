package ui;

import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;

import javax.imageio.ImageIO;
import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicReference;

// Provera prozora (izgled "skica" po logu) bez klikova misem: pravi prozor van ekrana, ucitava fajlove, salje prompt i
// otvara Podesavanja i prikacene fajlove; raspored mora biti ceo (kartice, istorija, sabloni). Posle koraka - snimak (PNG).
//   java -Duser.home=<radni>\home -Dpapirco.data=<Desktop\Data> -cp ... ui.LayoutCheck <folder za snimke>
public final class LayoutCheck {

    private static AppWindow app;
    private static Stage stage;
    private static int failures;

    public static void main(String[] args) throws Exception {
        Path out = Path.of(args.length > 0 ? args[0] : "layout-shots");
        Files.createDirectories(out);
        Path data = Path.of(System.getProperty("papirco.data"));
        CountDownLatch up = new CountDownLatch(1);
        Platform.startup(() -> {
            try {
                app = new AppWindow();
                stage = new Stage();
                stage.setX(-30000);
                app.start(stage);
                stage.setX(-30000);
            } catch (Exception e) {
                e.printStackTrace();
            }
            up.countDown();
        });
        up.await();
        Platform.setImplicitExit(false);
        try {
            check("izgled skica (app.css + sketch.css)", paperLoaded());
            checkLayout("prozor");
            shot(out, "1-start");

            call("doLoadDocumentFile", new Class<?>[]{File.class}, data.resolve("zaposleni_demo.xlsx").toFile());
            call("doLoadFormFile", new Class<?>[]{File.class, boolean.class}, data.resolve("Potvrda_o_zaposlenju.docx").toFile(), false);
            settle();
            check("kartice pokazuju ucitane fajlove " + texts("status-label"),
                    texts("status-label").stream().anyMatch(t -> t.contains("zaposleni_demo.xlsx"))
                            && texts("status-label").stream().anyMatch(t -> t.contains("Potvrda_o_zaposlenju.docx")));
            int before = transcript().size();
            ask("Koliko zaposlenih radi u IT sektoru?");
            check("prompt poslat jednom, stigao odgovor", userLines(before) == 1 && transcript().size() >= before + 2);
            shot(out, "2-answer");

            // prozori: Podesavanja i prikaceni fajlovi
            fx(() -> call("openSettingsModal", new Class<?>[0]));
            settle();
            Thread.sleep(400);
            shotWindow(out, "3-settings", "settings-panel");
            closeOtherWindows();
            fx(() -> call("showAttachedFilesModal", new Class<?>[0]));
            settle();
            Thread.sleep(400);
            shotWindow(out, "4-files", "settings-panel");
            closeOtherWindows();


            fx(() -> {
                utils.I18n.setLanguage(utils.I18n.Lang.EN);
                return null;
            });
            settle();
            check("engleski: naziv fajla nije preveden " + texts("status-label"),
                    texts("status-label").stream().anyMatch(t -> t.contains("zaposleni_demo.xlsx")));
            shot(out, "5-english");
            fx(() -> {
                utils.I18n.setLanguage(utils.I18n.Lang.SR);
                return null;
            });
        } catch (Throwable t) {
            t.printStackTrace();
            failures++;
        } finally {
            System.out.println(failures == 0 ? "LAYOUT OK" : "LAYOUT FAILURES: " + failures);
            Platform.exit();
            System.exit(failures == 0 ? 0 : 1);
        }
    }

    private static boolean paperLoaded() {
        return stage.getScene().getStylesheets().stream().anyMatch(s -> s.endsWith("/ui/sketch.css"));
    }

    // isti raspored u oba izgleda: obe kartice, istorija, sabloni, cet, polje za prompt, dugme za slanje
    private static void checkLayout(String what) throws Exception {
        Node root = stage.getScene().getRoot();
        int cards = count(root, "type-card");
        check(what + ": dve kartice za fajlove (" + cards + ")", cards == 2);
        check(what + ": istorija, sabloni, cet i prompt na ekranu", isShown((Node) get("historyPanel"))
                && isShown((Node) get("templatesPanel")) && isShown((Node) get("chatScroll")) && isShown((Node) get("promptField")));
        check(what + ": dugme Pošalji", ((Button) get("sendButton")).getText().startsWith("Pošalji") && isShown((Node) get("sendButton")));
        check(what + ": Izvezi razgovor i Podešavanja", count(root, "topbar-button") == 2);
    }

    private static int count(Node n, String styleClass) {
        int c = n.getStyleClass().contains(styleClass) ? 1 : 0;
        if (n instanceof Parent p) {
            for (Node ch : p.getChildrenUnmodifiable()) {
                c += count(ch, styleClass);
            }
        }
        return c;
    }

    // snimak drugog otvorenog prozora (modal) ciji sadrzaj ima datu klasu
    private static void shotWindow(Path dir, String name, String styleClass) throws Exception {
        fx(() -> {
            for (javafx.stage.Window w : new ArrayList<>(javafx.stage.Window.getWindows())) {
                if (w != stage && w.getScene() != null && find(w.getScene().getRoot(), styleClass) != null) {
                    ImageIO.write(toBuffered(w.getScene().snapshot(null)), "png", dir.resolve(name + ".png").toFile());
                    check("prozor " + name + " otvoren i snimljen", true);
                    return null;
                }
            }
            check("prozor " + name + " otvoren", false);
            return null;
        });
    }

    private static void closeOtherWindows() throws Exception {
        fx(() -> {
            for (javafx.stage.Window w : new ArrayList<>(javafx.stage.Window.getWindows())) {
                if (w != stage) {
                    w.hide();
                }
            }
            return null;
        });
        settle();
    }

    private static void check(String what, boolean ok) {
        System.out.println((ok ? "PASS " : "FAIL ") + what);
        if (!ok) {
            failures++;
        }
    }

    private static void ask(String prompt) throws Exception {
        fx(() -> {
            ((TextArea) get("promptField")).setText(prompt);
            return call("submitPrompt", new Class<?>[0]);
        });
        Thread.sleep(300);
        for (int i = 0; i < 300 && (Boolean) get("busy"); i++) {
            Thread.sleep(100);
        }
        settle();
    }

    @SuppressWarnings("unchecked")
    private static List<String> transcript() throws Exception {
        return (List<String>) get("chatTranscript");
    }

    private static int userLines(int from) throws Exception {
        List<String> t = transcript();
        int n = 0;
        for (int i = from; i < t.size(); i++) {
            if (t.get(i).matches("\\[[^]]*] (Vi|You): .*")) {
                n++;
            }
        }
        return n;
    }

    private static boolean isShown(Node n) {
        return n != null && n.getScene() == stage.getScene() && n.isVisible();
    }

    private static List<String> texts(String styleClass) throws Exception {
        List<String> out = new ArrayList<>();
        fx(() -> {
            collect(stage.getScene().getRoot(), styleClass, out);
            return null;
        });
        return out;
    }

    private static void collect(Node n, String styleClass, List<String> out) {
        if (n.getStyleClass().contains(styleClass) && n instanceof javafx.scene.control.Labeled l && n.isVisible()
                && (n.getParent() == null || n.getParent().isVisible())) {
            out.add(l.getText());
        }
        if (n instanceof Parent p) {
            p.getChildrenUnmodifiable().forEach(c -> collect(c, styleClass, out));
        }
    }

    private static Node find(Node n, String styleClass) {
        if (n.getStyleClass().contains(styleClass)) {
            return n;
        }
        if (n instanceof Parent p) {
            for (Node c : p.getChildrenUnmodifiable()) {
                Node f = find(c, styleClass);
                if (f != null) {
                    return f;
                }
            }
        }
        return null;
    }

    private static void shot(Path dir, String name) throws Exception {
        settle();
        fx(() -> {
            Scene s = stage.getScene();
            ImageIO.write(toBuffered(s.snapshot(null)), "png", dir.resolve(name + ".png").toFile());
            return null;
        });
    }

    private static java.awt.image.BufferedImage toBuffered(javafx.scene.image.WritableImage img) {
        int w = (int) img.getWidth();
        int h = (int) img.getHeight();
        java.awt.image.BufferedImage out = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_ARGB);
        javafx.scene.image.PixelReader r = img.getPixelReader();
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                out.setRGB(x, y, r.getArgb(x, y));
            }
        }
        return out;
    }

    private static void settle() throws Exception {
        for (int i = 0; i < 3; i++) {
            fx(() -> null);
            Thread.sleep(150);
        }
    }

    private interface Fx {
        Object run() throws Exception;
    }

    private static void fx(Fx f) throws Exception {
        CountDownLatch l = new CountDownLatch(1);
        AtomicReference<Throwable> err = new AtomicReference<>();
        Platform.runLater(() -> {
            try {
                f.run();
            } catch (Throwable t) {
                err.set(t);
            }
            l.countDown();
        });
        l.await();
        if (err.get() != null) {
            throw new RuntimeException(err.get());
        }
    }

    private static Object call(String name, Class<?>[] types, Object... argv) throws Exception {
        Method m = AppWindow.class.getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m.invoke(app, argv);
    }

    private static Object get(String name) throws Exception {
        Field f = AppWindow.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(app);
    }
}
