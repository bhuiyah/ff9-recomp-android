package com.ff9recomp;

import java.util.HashMap;
import java.util.Map;

/**
 * The panels' own words (CompanionView, the missable warnings) in the game's language, when there
 * is a translation for it (GitHub issue 80: Spanish). The engine sends the game's language as
 * "lang" in the companion state (Core/Companion.cs: Localization.CurrentSymbol: US UK JP GR FR IT ES);
 * names from the game (items, enemies, places, abilities) already come in the game's language.
 * Anything without a translation stays in English.
 */
final class PanelText {
    /** The game's language symbol, as the engine last sent it ("" before the first state). */
    static volatile String lang = "";

    static boolean es() { return "ES".equals(lang); }

    private static final Map<String, String> ES = new HashMap<>();
    private static void es(String en, String es) { ES.put(en, es); }

    static {
        // tabs, buttons
        es("Auto", "Auto"); es("Abilities", "Habilidades"); es("Map", "Mapa"); es("Items", "Objetos");
        es("Key items", "Obj. clave"); es("Extras", "Extras");
        es("Menu", "Menú"); es("Save", "Guardar"); es("Load", "Cargar"); es("Speed", "Velocidad");
        es("Battles", "Combates"); es("Battle+", "Combate+");
        es("No battles", "Sin combates"); es("Normal speed", "Vel. normal");
        es("‹ Back", "‹ Atrás"); es("Close", "Cerrar"); es("More", "Más");
        es("All enemies", "Todos los enemigos"); es("All allies", "Todos los aliados");
        // the header
        es("Battle", "Combate"); es("World map", "Mapa del mundo"); es("Time", "Tiempo"); es("Gil", "Guiles");
        // battle
        es("Waiting...", "Esperando..."); es("Waiting", "Esperando");
        es("Enemies", "Enemigos"); es("Party", "Grupo"); es("Enemy", "Enemigo");
        es("HP", "PV"); es("MP", "PM"); es("ATB", "BTC"); es("TRN", "TRC"); es("TRANCE", "TRANCE"); es("READY", "LISTO");
        es("Nothing to use", "Nada que usar"); es("No items", "Sin objetos"); es("No key items", "Sin objetos clave");
        es("No enemies in sight", "No hay enemigos a la vista"); es("Nothing here yet", "Aún no hay nada aquí");
        es("Weak", "Débil"); es("Weak ×2", "Débil ×2"); es("Half", "Mitad"); es("Halves", "Reduce");
        es("Immune", "Inmune"); es("Absorbs", "Absorbe"); es("Status immunities", "Inmune a estados");
        es("Left to steal", "Por robar"); es("Steal", "Robar"); es("Drops", "Deja"); es("EXP · Gil", "Exp. · Guiles");
        es("nothing left", "nada"); es("none", "ninguno");
        es("The equipment teaches nothing new", "El equipo no enseña nada nuevo");
        es("learnt", "aprendida"); es("used", "usado");
        // elements (Core/Companion.cs ElementNames)
        es("Fire", "Fuego"); es("Ice", "Hielo"); es("Thunder", "Rayo"); es("Earth", "Tierra"); es("Water", "Agua");
        es("Wind", "Viento"); es("Holy", "Sagrado"); es("Shadow", "Sombra");
        // statuses (the game's BattleStatus names, as the engine sends them)
        es("Petrify", "Piedra"); es("Venom", "Veneno+"); es("Virus", "Virus"); es("Silence", "Mudez");
        es("Blind", "Ceguera"); es("Darkness", "Ceguera"); es("Trouble", "Discordia"); es("Zombie", "Zombi");
        es("EasyKill", "Muerte fácil"); es("Death", "Muerte"); es("LowHP", "PV bajos"); es("Confuse", "Confusión");
        es("Berserk", "Locura"); es("Stop", "Paro"); es("AutoLife", "Lázaro"); es("Trance", "Trance");
        es("Defend", "Defensa"); es("Poison", "Veneno"); es("Sleep", "Sueño"); es("Regen", "Revitalia");
        es("Haste", "Prisa"); es("Slow", "Freno"); es("Float", "Levitación"); es("Shell", "Escudo");
        es("Protect", "Coraza"); es("Heat", "Calor"); es("Freeze", "Congelación"); es("Vanish", "Invisible");
        es("Doom", "Condena"); es("Mini", "Mini"); es("Reflect", "Espejo"); es("Jump", "Salto");
        es("GradualPetrify", "Piedra gradual");
        // notes
        es("Random battles on", "Combates aleatorios activados"); es("No random battles", "Sin combates aleatorios");
        es("Battle assistance on", "Ayuda en combate activada"); es("Battle assistance off", "Ayuda en combate desactivada");
        es("9999 damage on", "Daño 9999 activado"); es("9999 damage off", "Daño 9999 desactivado");
        es("Pixel Guide could not open", "No se pudo abrir Pixel Guide");
        es("Can be missed here: see Auto", "Se puede perder aquí: mira Auto");
        es("Save to which slot?", "¿En qué ranura guardar?"); es("Load which slot?", "¿Qué ranura cargar?"); es("Empty", "Vacía");
        // extras
        es("High speed", "Alta velocidad"); es("Battle assist", "Ayuda en combate"); es("9999 damage", "Daño 9999");
        es("ON", "SÍ"); es("OFF", "NO");
        es("Successful steals", "Robos con éxito"); es("Frogs caught", "Ranas atrapadas"); es("Dragons slain", "Dragones vencidos");
        es("Treasure hunter points", "Puntos de cazatesoros"); es("Chocographs", "Chocogramas");
        es("Cards (won / lost / draw)", "Cartas (ganadas / perdidas / empates)");
        es("time is up", "se acabó el tiempo");
        // the DS view
        es("Guide", "Guía"); es("COMMAND", "COMANDO"); es("Weak to", "Débil a"); es("Still to steal", "Por robar"); es("Back", "Atrás");
        es("Don't miss:", "No te pierdas:"); es("Whole world", "Mundo entero"); es("Close up", "De cerca"); es("Airship", "Aeronave");
        es("What are you looking for, kupo?", "¿Qué buscas, kupó?"); es("Touch the book for the guide.", "Toca el libro para ver la guía.");
        es("Leave", "Salir"); es("Leave the game", "Salir del juego");
        es("Can be missed", "Se puede perder"); es("Records", "Récords"); es("Save state", "Guardar estado"); es("Load state", "Cargar estado");
        es("Nothing can be missed right now, kupo.", "Ahora no hay nada que perder, kupó.");
        es("The map isn't here yet, kupo.", "El mapa aún no está aquí, kupó.");
        es("Settings > Second screen turns these off.", "Se desactivan en Settings > Second screen.");
    }

    /** s in the game's language, or s itself. */
    static String t(String s) {
        if (s == null || !es()) return s;
        String r = ES.get(s);
        return r != null ? r : s;
    }

    static String speed(String factor) { return es() ? "Velocidad " + factor + "×" : "Speed " + factor + "×"; }
    static String turn(String name) { return es() ? "Turno de " + name : name + "'s turn"; }
    static String lv(int lv) { return (es() ? "Nv " : "Lv ") + lv; }
    static String ap(int ap, int max) { return ap + " / " + max + (es() ? " PH" : " AP"); }
    static String hp(String v) { return v + (es() ? " PV" : " HP"); }
    static String left(String hms) { return es() ? "quedan " + hms : hms + " left"; }
    static String equipment(String name) { return es() ? "Equipo de " + name : name + "'s equipment"; }
    static String learning(int n) { return (es() ? "Aprendiendo  " : "Learning  ") + n; }
    static String andMore(int n) { return es() ? "y " + n + " más" : "and " + n + " more"; }
    static String canMiss(int n) { return (es() ? "Se puede perder aquí: " : "Can be missed here: ") + n; }
    static String map(boolean chocobo, boolean airship) {
        return es() ? "▲ Tú" + (chocobo ? "   ● Chocobo" : "") + (airship ? "   ● Aeronave" : "")
                    : "▲ You" + (chocobo ? "   ● Chocobo" : "") + (airship ? "   ● Airship" : "");
    }

    /** The world map's corner hint: what a tap on the map does. */
    static String worldToggle(boolean close) {
        return es() ? (close ? "Toca: mundo entero" : "Toca: de cerca") : (close ? "Tap: whole world" : "Tap: close up");
    }

    private PanelText() { }
}
