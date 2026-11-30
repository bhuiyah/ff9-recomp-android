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

    /** The stretch the story is in, or null. */
    static Stretch at(int sc) {
        if (sc <= 0) return null;
        for (Stretch s : ALL) if (sc >= s.from && sc < s.to) return s;
        return null;
    }

    private Missables() { }
}
