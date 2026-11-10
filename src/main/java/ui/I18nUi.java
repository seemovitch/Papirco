package ui;

//Prevod prozora na izabrani jezik (utils.I18n) bez menjanja koda koji pravi prozore: prati sve prozore aplikacije i
//sve cvorove u njima (i one koji se dodaju kasnije - poruke, redovi istorije, kartice, modali) i tekst svakog
//natpisa/dugmeta/polja prevodi pri prikazu. Srpski original se cuva uz cvor, pa se jezik menja odmah, u oba smera.
//Poruke korisnika i tekst koji korisnik kuca se ne prevode.
//made by: @seemovitch

import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.ComboBoxBase;
import javafx.scene.control.Labeled;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Tooltip;
import javafx.scene.text.Text;
import javafx.stage.Stage;
import javafx.stage.Window;
import utils.I18n;

import java.util.Map;

final class I18nUi {

    static final String SKIP = "i18n.skip";
    private static final String ORIGINAL = "i18n.sr";
    private static final String PROMPT_ORIGINAL = "i18n.sr.prompt";
    private static final String TOOLTIP_ORIGINAL = "i18n.sr.tooltip";
    private static final String TITLE_ORIGINAL = "i18n.sr.title";
    private static final String WATCHED = "i18n.watched";
    private static boolean installed;
    private static boolean applying;

    private I18nUi() {
    }

    // Jednom, na pocetku: prati sve prozore (glavni, modali, dijalozi, meniji)
    static void install() {
        if (installed) {
            return;
        }
        installed = true;
        Window.getWindows().addListener((ListChangeListener<Window>) c -> {
            while (c.next()) {
                for (Window w : c.getAddedSubList()) {
                    watch(w);
                }
            }
        });
        Window.getWindows().forEach(I18nUi::watch);
        I18n.onChange(l -> javafx.application.Platform.runLater(() -> Window.getWindows().forEach(I18nUi::refresh)));
    }

    // Tekst koji je postavio kod (srpski) za izabrani jezik
    static String tr(String sr) {
        return I18n.t(sr);
    }

    private static void watch(Window w) {
        Map<Object, Object> props = w.getProperties();
        if (props.containsKey(WATCHED)) {
            return;
        }
        props.put(WATCHED, Boolean.TRUE);
        if (w.getScene() != null) {
            watch(w.getScene());
        }
        w.sceneProperty().addListener((o, a, b) -> {
            if (b != null) {
                watch(b);
            }
        });
        if (w instanceof Stage s) {
            title(s);
            s.titleProperty().addListener((o, a, b) -> {
                if (!applying) {
                    s.getProperties().put(TITLE_ORIGINAL, b);
                    title(s);
                }
            });
        }
    }

    private static void title(Stage s) {
        Object orig = s.getProperties().computeIfAbsent(TITLE_ORIGINAL, k -> s.getTitle());
        if (orig instanceof String o && !s.titleProperty().isBound()) {
            set(() -> s.setTitle(tr(o)));
        }
    }

    private static void watch(Scene scene) {
        if (scene.getRoot() != null) {
            node(scene.getRoot());
        }
        scene.rootProperty().addListener((o, a, b) -> {
            if (b != null) {
                node(b);
            }
        });
    }

    private static void node(Node n) {
        Map<Object, Object> props = n.getProperties();
        if (props.containsKey(SKIP)) {
            return;
        }
        if (!props.containsKey(WATCHED)) {
            props.put(WATCHED, Boolean.TRUE);
            if (n instanceof Labeled l) {
                l.textProperty().addListener(textListener(l));
                l.tooltipProperty().addListener((o, a, b) -> tooltip(l));
            }
            if (n instanceof Text t) {
                t.textProperty().addListener((o, a, b) -> {
                    if (!applying) {
                        t.getProperties().put(ORIGINAL, b);
                        text(t);
                    }
                });
            }
            if (n instanceof TextInputControl in) {
                in.promptTextProperty().addListener((o, a, b) -> {
                    if (!applying) {
                        in.getProperties().put(PROMPT_ORIGINAL, b);
                        prompt(in);
                    }
                });
            }
            if (n instanceof ComboBoxBase<?> cb) {
                cb.promptTextProperty().addListener((o, a, b) -> {
                    if (!applying) {
                        cb.getProperties().put(PROMPT_ORIGINAL, b);
                        prompt(cb);
                    }
                });
            }
            if (n instanceof Parent p) {
                p.getChildrenUnmodifiable().addListener((ListChangeListener<Node>) c -> {
                    while (c.next()) {
                        for (Node added : c.getAddedSubList()) {
                            node(added);
                        }
                    }
                });
            }
        }
        apply(n);
        if (n instanceof Parent p) {
            for (Node child : p.getChildrenUnmodifiable()) {
                node(child);
            }
        }
    }

    private static ChangeListener<String> textListener(Labeled l) {
        return (o, a, b) -> {
            if (!applying) {
                l.getProperties().put(ORIGINAL, b);
                labeled(l);
            }
        };
    }

    private static void apply(Node n) {
        if (n instanceof Labeled l) {
            l.getProperties().putIfAbsent(ORIGINAL, l.getText());
            labeled(l);
            tooltip(l);
        } else if (n instanceof Text t) {
            t.getProperties().putIfAbsent(ORIGINAL, t.getText());
            text(t);
        }
        if (n instanceof TextInputControl in) {
            in.getProperties().putIfAbsent(PROMPT_ORIGINAL, in.getPromptText());
            prompt(in);
        }
        if (n instanceof ComboBoxBase<?> cb) {
            cb.getProperties().putIfAbsent(PROMPT_ORIGINAL, cb.getPromptText());
            prompt(cb);
        }
    }

    private static void labeled(Labeled l) {
        if (l.textProperty().isBound() || l.getProperties().containsKey(SKIP)) {
            return;
        }
        Object o = l.getProperties().get(ORIGINAL);
        if (o instanceof String s) {
            // poruke asistenta: i engleski zapis brojeva (1,312,000.50)
            String want = l.getStyleClass().contains("chat-bubble-ai") || l.getStyleClass().contains("chat-bubble-text")
                    ? I18n.message(s) : tr(s);
            if (want != null && !want.equals(l.getText())) {
                set(() -> l.setText(want));
            }
        }
    }

    private static void text(Text t) {
        if (t.textProperty().isBound()) {
            return;
        }
        Object o = t.getProperties().get(ORIGINAL);
        if (o instanceof String s) {
            String want = tr(s);
            if (!want.equals(t.getText())) {
                set(() -> t.setText(want));
            }
        }
    }

    private static void prompt(TextInputControl in) {
        Object o = in.getProperties().get(PROMPT_ORIGINAL);
        if (o instanceof String s && !in.promptTextProperty().isBound()) {
            String want = tr(s);
            if (!want.equals(in.getPromptText())) {
                set(() -> in.setPromptText(want));
            }
        }
    }

    private static void prompt(ComboBoxBase<?> cb) {
        Object o = cb.getProperties().get(PROMPT_ORIGINAL);
        if (o instanceof String s && !cb.promptTextProperty().isBound()) {
            String want = tr(s);
            if (!want.equals(cb.getPromptText())) {
                set(() -> cb.setPromptText(want));
            }
        }
    }

    private static void tooltip(Labeled l) {
        Tooltip tip = l.getTooltip();
        if (tip == null || tip.textProperty().isBound()) {
            return;
        }
        Object o = tip.getProperties().computeIfAbsent(TOOLTIP_ORIGINAL, k -> tip.getText());
        if (o instanceof String s) {
            String want = tr(s);
            if (!want.equals(tip.getText())) {
                set(() -> tip.setText(want));
            }
        }
    }

    private static void set(Runnable r) {
        boolean was = applying;
        applying = true;
        try {
            r.run();
        } finally {
            applying = was;
        }
    }

    // Promena jezika: ceo prozor ponovo, iz sacuvanih srpskih originala
    private static void refresh(Window w) {
        if (w instanceof Stage s) {
            title(s);
        }
        if (w.getScene() != null && w.getScene().getRoot() != null) {
            node(w.getScene().getRoot());
        }
    }
}
