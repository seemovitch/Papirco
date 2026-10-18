package agent;

//Ugradjeni korpus za trening klasifikatora entiteta: koje reci u recenici su ime/mesto/firma (ENTITET) a koje
//nisu. Mali, rucno pisan korpus (za razliku od IntentCorpus-a nema spoljasnji resurs) - entiteti su uglavnom
//prepoznati po velikom slovu, ali "prev=" obelezje (prethodna rec, vidi AIModel.tokenFeatures) omogucava da se
//prepozna i mesto napisano malim slovom kad odmah iza njega stoji predlog koji ga obicno uvodi, npr. "izdvoj
//sve iz beograda u excel" - ranije je "beograda" bilo progledano jer je veliko slovo bio skoro jedini signal.
//Namerno su za ovo naglaseni "iz"/"od"/"kod" (isti predlozi koje Filler.GENITIVE_PREPOSITION_BEFORE_BLANK vec
//smatra NEDVOSMISLENO genitivnim) - "u" je namerno MANJE naglasen, jer je u srpskom previse opste upotrebe
//("u kancelariji", "u tabelu") da bi sam po sebi bio pouzdan znak mesta; cist Naive Bayes nad nezavisnim
//obelezjima ovde ima granicu (poznat ustupak preciznosti: redja, potpuno nova rec posle "iz" koja NIJE mesto
//- npr. "prodavnice" - moze pokatkad biti pogresno prepoznata kao entitet; to je u praksi jeftino jer se dalje
//ionako provera da li entitet postoji u ucitanim podacima, ne pravi NIŠTA pogresno sam po sebi). Kad god se
//korpus promeni, poveca se VERSION i svaki sacuvan model se pri sledecem pokretanju ponovo istrenira (vidi
//AppWindow.loadOrBootstrapModel).
//made by: @seemovitch

import agent.AIModel.EntityTrainingExample;

import java.util.List;

public final class EntityCorpus {

    public static final int VERSION = 1;

    private EntityCorpus() {
    }

    public static List<EntityTrainingExample> examples() {
        return List.of(
                new EntityTrainingExample("Daj mi platu za sve koji zive u Beogradu", List.of("Beogradu")),
                new EntityTrainingExample("Pronadji sve o Novak Djokovic", List.of("Novak", "Djokovic")),
                new EntityTrainingExample("Prikazi mi sve podatke o Pera Peric", List.of("Pera", "Peric")),
                new EntityTrainingExample("Unesi podatke u tabelu", List.of()),
                new EntityTrainingExample("Popuni formular za registraciju", List.of()),
                new EntityTrainingExample("Kreiraj mi izvestaj o Mili Jovanovic", List.of("Mili", "Jovanovic")),
                new EntityTrainingExample("Ko zivi u Obrenovcu", List.of("Obrenovcu")),
                new EntityTrainingExample("Pera Peric radi u firmi Microsoft", List.of("Pera", "Peric", "Microsoft")),
                new EntityTrainingExample("Koja je cena proizvoda u tabeli", List.of()),
                new EntityTrainingExample("Izvuci mi ime i prezime iz dokumenta", List.of()),

                // "prev=" obelezje (predlog neposredno pre reci) - prepoznaje mesto i kad NIJE pisano velikim
                // slovom, sto je bio stvaran, prijavljen bag ("izdvoj sve iz beograda u eksel")
                new EntityTrainingExample("Izdvoj sve iz beograda u excel", List.of("beograda")),
                new EntityTrainingExample("Svi koji su iz nisa", List.of("nisa")),
                new EntityTrainingExample("ko zivi u obrenovcu", List.of("obrenovcu")),
                new EntityTrainingExample("daj mi sve iz novog sada", List.of("novog", "sada")),
                new EntityTrainingExample("izvoz svih podataka iz krusevca", List.of("krusevca")),
                new EntityTrainingExample("prikazi sve koji su iz nisa u excel", List.of("nisa")),
                new EntityTrainingExample("koliko ima zaposlenih u pancevu", List.of("pancevu")),
                new EntityTrainingExample("svi iz subotice", List.of("subotice")),
                new EntityTrainingExample("daj mi sve iz cacka", List.of("cacka")),
                new EntityTrainingExample("ko je iz valjeva", List.of("valjeva")),
                new EntityTrainingExample("zivi u leskovcu", List.of("leskovcu")),
                new EntityTrainingExample("stanovnici iz zrenjanina", List.of("zrenjanina")),
                new EntityTrainingExample("radi u kragujevcu", List.of("kragujevcu")),
                new EntityTrainingExample("dolazi iz sombora", List.of("sombora")),
                new EntityTrainingExample("preselio se u vranje", List.of("vranje")),
                new EntityTrainingExample("vraca se iz jagodine", List.of("jagodine")),

                // Negativni primeri da "prev=iz/u" ne znaci automatski entitet - mora da se slaze i sa ostalim
                // obelezjima (ovde su reci koje nigde drugde nisu vidjene kao entitet)
                new EntityTrainingExample("vratio se iz odmora", List.of()),
                new EntityTrainingExample("ostavio sam kisobran u kancelariji", List.of()),
                new EntityTrainingExample("izasao je iz zgrade", List.of()),
                new EntityTrainingExample("spava u krevetu", List.of())
        );
    }
}
