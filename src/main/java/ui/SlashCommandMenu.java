package ui;

import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

import java.util.List;
import java.util.Locale;

// Meni komandi iznad prompt polja: kad tekst pocne sa "/", iskoci lista komandi koje pocinju tako (strelice, Tab/Enter,
// klik, Esc). Izdvojeno iz AppWindow (Faza 3).
final class SlashCommandMenu {

    private final TextArea promptField;

    SlashCommandMenu(TextArea promptField) {
        this.promptField = promptField;
    }

    boolean isShowing() {
        return slashPopup.isShowing();
    }

    // ---- Meni komandi: kad prompt pocne sa "/", iznad polja iskoci lista komandi koje pocinju tako ----------------
    private record SlashCommand(String name, String hint) {
    }

    private static final List<SlashCommand> SLASH_COMMANDS = List.of(
            new SlashCommand("/nauci", "nauči novu reč ili nadimak:  /nauci <reč>  ili  /nauci <nadimak> = <vrednost>"),
            new SlashCommand("/ocisti", "obriši ceo razgovor sa ekrana"),
            new SlashCommand("/licence", "licence komponenti: Qwen3, llama.cpp, font, biblioteke"),
            new SlashCommand("/provera", "tačnost modela na zlatnom skupu i na tvojim lekcijama (Zorka 1.6)"),
            new SlashCommand("/nauceno", "šta sam naučio iz tvojih odgovora (Zorka 1.6)"),
            new SlashCommand("/zaboravi", "zaboravi naučenu lekciju:  /zaboravi <deo upita>  (Zorka 1.6)"));

    private final javafx.stage.Popup slashPopup = new javafx.stage.Popup();

    private final VBox slashItems = new VBox(2);

    private List<SlashCommand> slashShown = List.of();

    private int slashSelected = 0;

    void updateSlashMenu(String text) {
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

    void hideSlashMenu() {
        if (slashPopup.isShowing()) {
            slashPopup.hide();
        }
    }

    // Strelice gore/dole biraju stavku, Tab (ili Enter dok komanda nije potpuna) je unosi, Esc zatvara meni
    boolean handleSlashMenuKey(javafx.scene.input.KeyEvent e) {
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
}
