package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;

/** Where {@link AnswerWait}'s rules are used. Those classes need Minecraft (or a whole build), so this reads their
 *  source, as WallClockUseTest does: each place asks the rule with the values it is meant to. */
class AnswerSitesTest {
    static final String CLIENT = "adapter/client/src/mcbc/", RUN = CLIENT + "gather/GatherRun.java", SUPPLIES = "core/src/mcb/bot/Supplies.java";

    /** The file without its comments, white space folded. */
    static String code(String file) throws Exception {
        return Files.readString(Path.of(file)).replaceAll("(?s)/\\*.*?\\*/", " ").replaceAll("(?m)(^|\\s)//.*$", " ").replaceAll("\\s+", " ");
    }

    static void once(String file, String code) throws Exception {
        String s = code(file);
        int i = s.indexOf(code);
        assertTrue(i >= 0 && s.indexOf(code, i + 1) < 0, (i < 0 ? "not in " : "twice in ") + file + ": " + code);
    }

    @Test void lateOnlyWithClientRate() throws Exception {
        once(CLIENT + "Answers.java", "public static final int LATE = ClientRate.FOLLOW ? AnswerWait.late(ClientRate.LEAD) : 0;");
        once(CLIENT + "ClientRate.java", "public static final boolean STEP = \"step\".equals(MODE); public static final boolean LOCK = \"lock\".equals(MODE) || STEP; public static final boolean FOLLOW = \"follow\".equals(MODE) || LOCK;");
    }

    @Test void whatCountsAsAnswered() throws Exception {
        once(CLIENT + "Answers.java", "boolean settled(Minecraft mc) { return LocalClient.pendingPredictions == null || LocalClient.pendingPredictions.applyAsInt(mc.level) == 0; }");
        once(CLIENT + "Answers.java", "boolean filled(AbstractContainerMenu m) { return AnswerWait.filled(m.containerId == LocalClient.contentsArrived, LATE); }");
    }

    @Test void aStationIsDownWhenAnswered() throws Exception {
        once(RUN, "case \"placed\" -> { var down = AnswerWait.placed(++phaseT, mc.level.getBlockState(pos).is(station), Answers.settled(mc), Answers.LATE); "
            + "if (down == AnswerWait.Placed.YES) { placedStations.add(pos.immutable()); sub = \"walk\"; return null; } if (down == AnswerWait.Placed.NO) { badSpots.add(pos); sub = \"find\";");
    }

    @Test void aDepotChestIsDownWhenAnswered() throws Exception {
        once(RUN, "case \"placed\" -> { var down = AnswerWait.placed(++placeT, mc.level.getBlockState(spot).getBlock() instanceof ChestBlock, Answers.settled(mc), Answers.LATE); "
            + "if (down == AnswerWait.Placed.YES) { Storage.Box b = new Storage.Box(spot, null, \"chest\");");
        once(RUN, "if (down == AnswerWait.Placed.NO) { badSpots.add(spot); sub = \"place\";");
    }

    @Test void aDugCellIsFreeWhenAnswered() throws Exception {
        once(RUN, "boolean gone = mc.level.getBlockState(digPos).isAir(); if (gone && AnswerWait.dugPending(phaseT, Answers.settled(mc), Answers.LATE)) { "
            + "phaseT++; mc.options.keyAttack.setDown(false); AimFree.digTarget = null; return null; }");
    }

    @Test void theOwnMinersDropShowsWhenAnswered() throws Exception {
        once(CLIENT + "gather/OwnMine.java", "s = S.WAIT; t = 0; answerT = 0; return;");
        once(CLIENT + "gather/OwnMine.java", "case WAIT -> { if (mcb.gather.AnswerWait.dropPending(++answerT, mcbc.Answers.settled(mc), mcbc.Answers.LATE)) { t = 0; return; } if (t <= 2) return;");
    }

    @Test void aMenuIsOpenWhenFilled() throws Exception {
        once(RUN, "if (m != p.inventoryMenu && m.containerId != menuId && Chests.isBoxMenu(m) && Answers.filled(m)) return ++openT >= 4 ? OK : null; if (++t > 100) lateMenus++;");
        once(RUN, "if (isOpen(p.containerMenu) && Answers.filled(p.containerMenu)) { sub = \"opened\"; return OK; } if (++phaseT > OPEN_WAIT + Answers.LATE) { phaseT = 0; return");
    }

    @Test void aFurnaceIsEmptyWhenItStaysSo() throws Exception {
        once(RUN, "emptyT = menu.getSlot(0).getItem().isEmpty() && menu.getSlot(2).getItem().isEmpty() ? emptyT + 1 : 0; if (emptyT > 0 && AnswerWait.furnaceEmpty(emptyT, Answers.LATE)) return OK;");
    }

    @Test void theBuildersWaits() throws Exception {
        once(CLIENT + "GatherMod.java", "LocalClient.answersLate = Answers.LATE;");
        once(CLIENT + "LocalClient.java", "@Override public int answerTicks(int n) { return n + answersLate; }");
        once(CLIENT + "LocalClient.java", "boolean waitingForServer(int w) { if (answersLate > 0) return true; if (w == 0) waitStart = System.currentTimeMillis(); return System.currentTimeMillis() - waitStart < 2000; }");
        once(CLIENT + "LocalClient.java", "while (pendingPredictions.applyAsInt(mc.level) > 0 && n < 200 && (answersLate > 0 || System.currentTimeMillis() - t0 < 3000)) {");
        once("core/src/mcb/game/Client.java", "default int answerTicks(int n) { return n; }");
        once(SUPPLIES, "boolean ok = search(x, y, z, 6000) && travel(); for (int w = 0; w < 3 || w < c.answerTicks(3) && ok && looseCarried() + count(towerItem) <= had; w++) tick();");
        once(SUPPLIES, "for (int w = 0; w < 3 || w < c.answerTicks(3) && ok && looseCarried() + count(towerItem) + (wantItem ? count(want) : 0) <= had; w++) tick(); collectWalks++;");
        once(SUPPLIES, "for (int w = 0; w < c.answerTicks(12) && !c.containerOpen() && c.waitingForServer(w); w++) tick();");
        once(SUPPLIES, "for (int w = 0; w < c.answerTicks(16) && c.count(ItemInfo.SHULKER_BOX) <= had; w++) tick();");
        assertEquals(5, code(SUPPLIES).split("answerTicks\\(", -1).length - 1);
    }
}
