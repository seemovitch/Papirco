package ui;

//Izgled prozora "skica" po logu: app.css (osnova - velicine, razmaci, oblici) + sketch.css (boje, debele linije, tvrde
//senke). Svaki prozor (glavni, Podesavanja, prikaceni fajlovi, Uredjivac sablona, meni komandi) uzima stilove odavde.
//made by: @seemovitch

import javafx.collections.ObservableList;
import javafx.scene.Scene;

final class Theme {

    private static final String BASE = "/ui/app.css";
    private static final String SKETCH = "/ui/sketch.css";

    private Theme() {
    }

    static void apply(ObservableList<String> sheets) {
        sheets.setAll(url(BASE), url(SKETCH));
    }

    static void apply(Scene scene) {
        apply(scene.getStylesheets());
    }

    private static String url(String path) {
        return Theme.class.getResource(path).toExternalForm();
    }
}
