package ui;

//Odvojena start-tacka za AppWindow (JavaFX) - ako se AppWindow.main pokrene direktno, JVM ume da prijavi
//"JavaFX runtime components are missing" jer glavna klasa direktno nasledjuje Application; pokretanje
//preko posebne klase koja to ne radi zaobilazi tu proveru
//made by: @seemovitch

public class Launcher {
    public static void main(String[] args) {
        utils.AppPaths.prepare();
        AppWindow.main(args);
    }
}
