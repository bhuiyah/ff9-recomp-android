package com.ff9recomp;

/**
 * Missable warnings: what can only be done while the story is in a stretch it never comes back to.
 * Keyed on the game's own story clock, EventState.ScenarioCounter (gEventGlobal bytes 0-1, sent by
 * Core/Companion.cs as "sc"). A stretch runs from the counter value the game sets on reaching a place
 * to the one it sets on reaching the next; the values are the area anchors of a census of every
 * field script's counter writes (GameJawnsInc/Dream-World-IX, ff9mapkit flags.py SCENARIO_MILESTONES).
 *
 * Only the stretch the player is in is shown, named after the place they're in, and the reasons a
 * place can't be revisited are left out, so nothing ahead is spoiled. The lists are our own words.
 */
final class Missables {
    static final class Stretch {
        final int from, to;          // from <= sc < to
        final String place;   // "Before ..." is the list's heading itself
        String heading() { return place.startsWith("Before ") ? place + ":" : "Before you leave " + place + ":"; }
        final String[] things;
        Stretch(int from, int to, String place, String... things) { this.from = from; this.to = to; this.place = place; this.things = things; }
    }

    private static final String RIBBON = "Buying every one of Stiltzkin's eight bundles over the game earns a Ribbon.";

    static final Stretch[] ALL = {
        new Stretch(1000, 2020, "the Prima Vista and Alexandria",
            "The chests aboard the Prima Vista and on Alexandria's rooftops: you won't be back on board, nor up on those roofs.",
            "The sword fight in the play: the more the crowd loves it, the better the queen's reward. A perfect show earns a Moonstone, and 80 or more an achievement."),
        new Stretch(2020, 2500, "the Evil Forest",
            "The Evil Forest's chests: once you leave, the forest can't be explored again."),
        new Stretch(3000, 3710, "Lindblum",
            "The Festival of the Hunt happens once. Zidane wins 5,000 Gil, Freya a Coral Ring, Vivi the Theater Ship card.",
            "For Vivi to win (and its achievement), let Zidane and Freya fall in the fight with the Zaghnol."),
        new Stretch(3800, 4445, "Burmecia",
            "Stiltzkin, at the back of a courtyard in Burmecia: a bundle for 333 Gil. " + RIBBON),
        new Stretch(4650, 4990, "Cleyra",
            "Everything in Cleyra: its chests and the items lying around.",
            "Stiltzkin, upstairs at Cleyra's inn: a bundle for 444 Gil. " + RIBBON,
            "An achievement for leading Cleyra's people to safety, when the time comes."),
        new Stretch(5900, 6100, "Fossil Roo",
            "Stiltzkin, along Fossil Roo's paths: a bundle for 555 Gil. " + RIBBON),
        new Stretch(6300, 6600, "the Conde Petie Mountain Path",
            "Stiltzkin, on the mountain path: a bundle for 666 Gil. " + RIBBON),
        new Stretch(7010, 7200, "Alexandria",
            "Stiltzkin, in Alexandria's steeple: a bundle for 777 Gil. " + RIBBON),
        new Stretch(7550, 8000, "Treno",
            "The \"Hallucination\" Active Time Event, offered at the Card Stadium: leave the screen without watching it and it's gone."),
        new Stretch(9000, 9400, "Lindblum",
            "The \"Give Me My Money\" Active Time Event, one of the easiest to miss."),
        new Stretch(9605, 9800, "Oeilvert",
            "Oeilvert's chests: you can't come back.",
            "Stiltzkin, in a room partway through: a bundle for 888 Gil, with an Emerald in it. " + RIBBON),
        new Stretch(9990, 10000, "Mount Gulug",
            "Mount Gulug's chests: you can't come back."),
        new Stretch(10830, 10930, "Terra and Bran Bal",
            "The chests in Terra and Bran Bal: you can't come back.",
            "Stiltzkin, in Bran Bal's storage room (go in, out, and in again): a bundle for 2,222 Gil. " + RIBBON),
        new Stretch(10930, 11100, "Pandemonium",
            "Pandemonium's chests: you can't come back."),
        new Stretch(11100, 11765, "Before the end of the game",
            "Stiltzkin's last bundle, in Alexandria: 5,555 Gil, with a Moonstone in it. With all eight bought, he gives a Ribbon.",
            "Excalibur II: reach the room past the Gate to Space in Memoria in under 12 hours of play (the countdown is on the Extras tab).",
            "Past the Crystal World there's no way back: finish the side quests you want first."),
    };

    // Spanish (GitHub issue 80), by stretch start: the heading, then the things in the same order
    private static final String RIBBON_ES = "Comprar los ocho lotes de Stiltzkin a lo largo del juego te da una Cinta.";
    private static final java.util.Map<Integer, String[]> ES = new java.util.HashMap<>();
    private static void es(int from, String... t) { ES.put(from, t); }
    static {
        es(1000, "Antes de salir del Prima Vista y de Alexandria:",
            "Los cofres a bordo del Prima Vista y en los tejados de Alexandria: no volverás a subir a bordo ni a esos tejados.",
            "El duelo de espadas de la obra: cuanto más le guste al público, mejor será la recompensa de la reina. Una función perfecta da una Piedra lunar, y 80 o más, un logro.");
        es(2020, "Antes de salir del Bosque Maldito:",
            "Los cofres del Bosque Maldito: cuando salgas, ya no se podrá explorar.");
        es(3000, "Antes de salir de Lindblum:",
            "El Festival de la Caza solo se celebra una vez. Si gana Yitán, 5.000 guiles; si gana Freija, un Anillo de coral; si gana Vivi, la carta del barco teatro.",
            "Para que gane Vivi (y su logro), deja que Yitán y Freija caigan en el combate contra el Zaghnol.");
        es(3800, "Antes de salir de Burmecia:",
            "Stiltzkin, al fondo de un patio de Burmecia: un lote por 333 guiles. " + RIBBON_ES);
        es(4650, "Antes de salir de Cleyra:",
            "Todo lo de Cleyra: sus cofres y los objetos que hay por ahí.",
            "Stiltzkin, en el piso de arriba de la posada de Cleyra: un lote por 444 guiles. " + RIBBON_ES,
            "Un logro por poner a salvo a la gente de Cleyra, cuando llegue el momento.");
        es(5900, "Antes de salir de Fossil Roo:",
            "Stiltzkin, por los caminos de Fossil Roo: un lote por 555 guiles. " + RIBBON_ES);
        es(6300, "Antes de salir del camino de la montaña de Conde Petie:",
            "Stiltzkin, en el camino de la montaña: un lote por 666 guiles. " + RIBBON_ES);
        es(7010, "Antes de salir de Alexandria:",
            "Stiltzkin, en el campanario de Alexandria: un lote por 777 guiles. " + RIBBON_ES);
        es(7550, "Antes de salir de Treno:",
            "El Active Time Event \"Hallucination\", que se ofrece en el estadio de cartas: si sales de la pantalla sin verlo, se pierde.");
        es(9000, "Antes de salir de Lindblum:",
            "El Active Time Event \"Give Me My Money\", uno de los más fáciles de perder.");
        es(9605, "Antes de salir de Oeilvert:",
            "Los cofres de Oeilvert: no podrás volver.",
            "Stiltzkin, en una sala a mitad de camino: un lote por 888 guiles, con una Esmeralda. " + RIBBON_ES);
        es(9990, "Antes de salir del Monte Gulug:",
            "Los cofres del Monte Gulug: no podrás volver.");
        es(10830, "Antes de salir de Terra y Bran Bal:",
            "Los cofres de Terra y Bran Bal: no podrás volver.",
            "Stiltzkin, en el almacén de Bran Bal (entra, sal y vuelve a entrar): un lote por 2.222 guiles. " + RIBBON_ES);
        es(10930, "Antes de salir de Pandemónium:",
            "Los cofres de Pandemónium: no podrás volver.");
        es(11100, "Antes del final del juego:",
            "El último lote de Stiltzkin, en Alexandria: 5.555 guiles, con una Piedra lunar. Con los ocho comprados, te da una Cinta.",
            "Excalibur II: llega a la sala que hay pasada la Puerta al Espacio en Memoria en menos de 12 horas de juego (la cuenta atrás está en la pestaña Extras).",
            "Pasado el Mundo de Cristal no hay vuelta atrás: termina antes las misiones secundarias que quieras.");
    }

    // the same things in a few words, for the DS view's line under the place's name (English, then Spanish)
    private static final java.util.Map<Integer, String[][]> BRIEF = new java.util.HashMap<>();
    private static String[] a(String... s) { return s; }
    private static void brief(int from, String[] en, String[] es) { BRIEF.put(from, new String[][] { en, es }); }
    static {
        brief(1000, a("chests on board, on the roofs", "the sword fight's reward"), a("cofres a bordo y en los tejados", "la recompensa del duelo"));
        brief(2020, a("the forest's chests"), a("los cofres del bosque"));
        brief(3000, a("the Festival of the Hunt", "Vivi winning the Hunt"), a("el Festival de la Caza", "que Vivi gane la Caza"));
        brief(3800, a("Stiltzkin's bundle, 333 Gil"), a("el lote de Stiltzkin, 333 guiles"));
        brief(4650, a("Cleyra's chests and items", "Stiltzkin's bundle, 444 Gil", "Cleyra's people, led to safety"), a("cofres y objetos de Cleyra", "el lote de Stiltzkin, 444 guiles", "salvar a la gente de Cleyra"));
        brief(5900, a("Stiltzkin's bundle, 555 Gil"), a("el lote de Stiltzkin, 555 guiles"));
        brief(6300, a("Stiltzkin's bundle, 666 Gil"), a("el lote de Stiltzkin, 666 guiles"));
        brief(7010, a("Stiltzkin's bundle, 777 Gil"), a("el lote de Stiltzkin, 777 guiles"));
        brief(7550, a("the \"Hallucination\" event"), a("el evento \"Hallucination\""));
        brief(9000, a("the \"Give Me My Money\" event"), a("el evento \"Give Me My Money\""));
        brief(9605, a("Oeilvert's chests", "Stiltzkin's bundle, 888 Gil"), a("los cofres de Oeilvert", "el lote de Stiltzkin, 888 guiles"));
        brief(9990, a("Mount Gulug's chests"), a("los cofres del Monte Gulug"));
        brief(10830, a("chests in Terra and Bran Bal", "Stiltzkin's bundle, 2,222 Gil"), a("cofres de Terra y Bran Bal", "el lote de Stiltzkin, 2.222 guiles"));
        brief(10930, a("Pandemonium's chests"), a("los cofres de Pandemónium"));
        brief(11100, a("Stiltzkin's last bundle", "Excalibur II", "your side quests"), a("el último lote de Stiltzkin", "Excalibur II", "tus misiones secundarias"));
    }

    /** The things in a few words each, in the game's language. */
    static String[] brief(Stretch s) {
        String[][] t = BRIEF.get(s.from);
        return t == null ? new String[0] : t[PanelText.es() ? 1 : 0];
    }

    /** The heading in the game's language. */
    static String heading(Stretch s) {
        String[] t = PanelText.es() ? ES.get(s.from) : null;
        return t != null && t.length == s.things.length + 1 ? t[0] : s.heading();
    }

    /** The things in the game's language. */
    static String[] things(Stretch s) {
        String[] t = PanelText.es() ? ES.get(s.from) : null;
        return t != null && t.length == s.things.length + 1 ? java.util.Arrays.copyOfRange(t, 1, t.length) : s.things;
    }

    /** The stretch the story is in, or null. */
    static Stretch at(int sc) {
        if (sc <= 0) return null;
        for (Stretch s : ALL) if (sc >= s.from && sc < s.to) return s;
        return null;
    }

    private Missables() { }
}
