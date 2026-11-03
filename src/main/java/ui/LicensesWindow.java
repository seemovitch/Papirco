package ui;

//Prozor "Licence": spisak komponenti i pun tekst licenci (Apache 2.0 - Qwen3 i Java biblioteke, MIT - llama.cpp,
//SIL OFL - font). Isporuka tih tekstova je jedina obaveza za besplatnu komercijalnu upotrebu. Otvara se iz
//Podesavanja ili komandom /licence.
//made by: @seemovitch

import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.stage.Stage;
import javafx.stage.Window;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

final class LicensesWindow {

    // naslov odeljka -> fajl u resources/licenses
    static final Map<String, String> FILES = new LinkedHashMap<>();

    static {
        FILES.put("Pregled", "THIRD-PARTY.txt");
        FILES.put("Qwen3 (Apache License 2.0)", "Qwen3-LICENSE.txt");
        FILES.put("llama.cpp (MIT License)", "llama.cpp-LICENSE.txt");
        FILES.put("Liberation Sans (SIL Open Font License 1.1)", "LiberationSans-OFL.txt");
    }

    private LicensesWindow() {
    }

    // Svi tekstovi jedan ispod drugog, sa naslovima
    static String allText() {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : FILES.entrySet()) {
            if (sb.length() > 0) {
                sb.append("\n\n");
            }
            sb.append("==================== ").append(e.getKey()).append(" ====================\n\n");
            try (InputStream in = LicensesWindow.class.getResourceAsStream("/licenses/" + e.getValue())) {
                sb.append(in == null ? "(tekst nije pronađen u aplikaciji)" : new String(in.readAllBytes(), StandardCharsets.UTF_8));
            } catch (IOException ex) {
                sb.append("(tekst nije pročitan: ").append(ex.getMessage()).append(")");
            }
        }
        return sb.toString();
    }

    static void show(Window owner) {
        Stage stage = new Stage();
        stage.initOwner(owner);
        stage.setTitle("Papirco - licence");
        TextArea text = new TextArea(allText());
        text.setEditable(false);
        text.setWrapText(true);
        text.setStyle("-fx-font-family: 'Consolas', monospace; -fx-font-size: 12px;");
        Button close = new Button("Zatvori");
        close.setOnAction(e -> stage.close());
        HBox bottom = new HBox(close);
        bottom.setPadding(new Insets(8));
        bottom.setStyle("-fx-alignment: center-right;");
        BorderPane root = new BorderPane(text, null, null, bottom, null);
        stage.setScene(new Scene(root, 760, 580));
        stage.show();
    }
}
