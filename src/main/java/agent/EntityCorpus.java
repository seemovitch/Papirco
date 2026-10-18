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

    public static final int VERSION = 2;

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
                new EntityTrainingExample("spava u krevetu", List.of()),

                // v2 (Zorka 1.7): vise primera da bi bogatija obelezja (sledeca rec, zavrsetak reci) imala iz cega da uce.
                // Osobe u padezima (ime + prezime), mesta malim i velikim slovom, cirilica - druga imena i mesta nego u
                // zlatnom skupu (golden-entity.tsv), da provera ostane posten test
                new EntityTrainingExample("Napravi uplatnicu za Teodoru Simić", List.of("Teodoru", "Simić")),
                new EntityTrainingExample("popuni zahtev za Vuka Lazića iz Pirota", List.of("Vuka", "Lazića", "Pirota")),
                new EntityTrainingExample("koji je broj telefona Sare Popović", List.of("Sare", "Popović")),
                new EntityTrainingExample("plata Nemanje Tomića", List.of("Nemanje", "Tomića")),
                new EntityTrainingExample("pronađi Jovana Babića", List.of("Jovana", "Babića")),
                new EntityTrainingExample("Aleksandar Mitić je iz Bora", List.of("Aleksandar", "Mitić", "Bora")),
                new EntityTrainingExample("sve informacije o Katarini Vasić", List.of("Katarini", "Vasić")),
                new EntityTrainingExample("izdaj priznanicu za Uroša Pešića", List.of("Uroša", "Pešića")),
                new EntityTrainingExample("dodaj Milenu Ćirić iz Loznice", List.of("Milenu", "Ćirić", "Loznice")),
                new EntityTrainingExample("adresa Gorana Bogdanovića", List.of("Gorana", "Bogdanovića")),
                new EntityTrainingExample("Tamara Živković radi u Kikindi", List.of("Tamara", "Živković", "Kikindi")),
                new EntityTrainingExample("prikaži podatke o Vladimiru Stankoviću", List.of("Vladimiru", "Stankoviću")),
                new EntityTrainingExample("ko radi u loznici", List.of("loznici")),
                new EntityTrainingExample("sve iz zaječara u excel", List.of("zaječara")),
                new EntityTrainingExample("zaposleni iz Kikinde", List.of("Kikinde")),
                new EntityTrainingExample("učenici iz Vršca", List.of("Vršca")),
                new EntityTrainingExample("prosek plata u Rumi", List.of("Rumi")),
                new EntityTrainingExample("ko živi u Inđiji ili Paraćinu", List.of("Inđiji", "Paraćinu")),
                new EntityTrainingExample("škole iz prokuplja", List.of("prokuplja")),
                new EntityTrainingExample("izvezi sve iz negotina u word", List.of("negotina")),
                new EntityTrainingExample("koliko zaposlenih ima u Ćupriji", List.of("Ćupriji")),
                new EntityTrainingExample("najveća plata u Aranđelovcu", List.of("Aranđelovcu")),
                new EntityTrainingExample("Направи уплатницу за Теодору Симић", List.of("Теодору", "Симић")),
                new EntityTrainingExample("ко ради у Пироту", List.of("Пироту")),
                new EntityTrainingExample("подаци о Вуку Лазићу из Бора", List.of("Вуку", "Лазићу", "Бора")),

                // reci iz domena (plata, tabela, iznos, zaposlen, obrasci...) koje NISU entiteti, i kad stoje iza "iz"/"u"
                // ili velikim slovom na pocetku
                new EntityTrainingExample("koja je prosečna plata", List.of()),
                new EntityTrainingExample("prikaži sve iz dokumenta", List.of()),
                new EntityTrainingExample("izvezi rezultat u excel", List.of()),
                new EntityTrainingExample("Napravi uplatnicu za sve", List.of()),
                new EntityTrainingExample("popuni formular sa podacima", List.of()),
                new EntityTrainingExample("ko nije zaposlen u firmi", List.of()),
                new EntityTrainingExample("koliko ima redova u tabeli", List.of()),
                new EntityTrainingExample("ko ima najveći iznos", List.of()),
                new EntityTrainingExample("uplatnica sa iznosom 3000", List.of()),
                new EntityTrainingExample("spoji dokumente u word", List.of()),
                new EntityTrainingExample("pošalji mi izveštaj o platama", List.of()),
                new EntityTrainingExample("broj telefona i adresa", List.of()),
                new EntityTrainingExample("svi koji su zaposleni", List.of()),
                new EntityTrainingExample("Prikaži kolone iz ove tabele", List.of()),
                new EntityTrainingExample("napravi priznanicu za svakog iz spiska", List.of()),
                new EntityTrainingExample("Popuni zahtev za informacije", List.of()),
                new EntityTrainingExample("zaposleni sa platom većom od 1000", List.of()),
                new EntityTrainingExample("koji je email direktora", List.of()),
                new EntityTrainingExample("Izvuci podatke iz fajla", List.of()),
                new EntityTrainingExample("upiši moje ime u obrazac", List.of()),
                new EntityTrainingExample("došao je iz banke", List.of()),
                new EntityTrainingExample("dokument je u folderu", List.of())
        );
    }
}
