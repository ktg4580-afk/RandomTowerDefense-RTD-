package server;

import java.util.Random;

public final class MonsterGameTest {
    private static void check(boolean ok, String why) {
        if (!ok) throw new AssertionError(why);
    }
    private static final class ZeroRandom extends Random {
        @Override public int nextInt(int bound) { return 0; }
    }
    private static void checkServerCombat() {
        DiceGame dice = new DiceGame(10, 20, new ZeroRandom());
        MonsterGame game = new MonsterGame(dice, new ZeroRandom());
        DiceGame.PlayerField field = dice.player(10);
        field.cells[0] = new DiceGame.Dice("BASIC", 2);
        field.upgrades[0] = 1;

        game.tick();
        MonsterGame.Monster target = game.lane(10).monsters.get(0);
        check(target.hp == 9, "launch leaves HP unchanged until impact");
        check(game.attackEvents().equals(java.util.List.of("/ATTACK 10 1 " + target.id + " 1")),
                "launch identifies player, tick, target, and firing cell");
        game.tick();
        check(game.lane(10).monsters.get(0).hp == 6, "server applies level and upgrade damage");
        check(game.lane(20).monsters.get(0).hp == 9, "opponent lane remains independent");
        game.tick();
        game.tick();
        check(!game.lane(10).monsters.contains(target), "server removes the defeated monster");
        check(field.sp == 100 + MonsterGame.KILL_REWARD, "server grants the kill reward");
    }

    private static void checkWaveProgression() {
        DiceGame dice = new DiceGame(10, 20, new ZeroRandom());
        MonsterGame game = new MonsterGame(dice, new ZeroRandom());
        int[] expectedHp = {9, 13, 18, 24, 31, 39, 48, 58, 70};
        int[] totalKillsToAdvance = {20, 50, 90, 140, 200, 270, 350, 440};
        for (var field : dice.fields()) {
            for (int cell = 0; cell < field.cells.length; cell++) {
                field.cells[cell] = new DiceGame.Dice("RAPID", 5);
            }
        }
        int expectedWave = 1;
        double previousSpeed = 0;
        int lastSpawnWave = 0;
        int lastFinalSpawnTick = 0;
        for (int tick = 1; tick <= 500; tick++) {
            game.tick();
            int kills = (dice.player(10).sp + dice.player(20).sp - 200) / MonsterGame.KILL_REWARD;
            if (expectedWave < 9 && kills >= totalKillsToAdvance[expectedWave - 1]) expectedWave++;
            check(game.wave() == expectedWave, "wave changes only at the combined kill threshold");
            int completedKills = expectedWave == 1 ? 0 : totalKillsToAdvance[expectedWave - 2];
            String progress = expectedWave == 9 ? "/WAVE_PROGRESS 0 0"
                    : "/WAVE_PROGRESS " + (kills - completedKills) + " " + (10 + expectedWave * 10);
            check(game.waveProgress().equals(progress), "shared progress resets at each wave");
            var first = game.lane(10).monsters;
            var second = game.lane(20).monsters;
            check(first.size() == second.size(), "both lanes spawn together");
            if (!first.isEmpty()) {
                var monster = first.get(0);
                check(monster.maxHp == expectedHp[expectedWave - 1] && second.get(0).maxHp == monster.maxHp,
                        "both lanes use current wave HP");
                if (lastSpawnWave != expectedWave) {
                    check(monster.speed > previousSpeed, "later waves increase movement speed");
                    previousSpeed = monster.speed;
                    lastSpawnWave = expectedWave;
                }
                if (expectedWave == 9) {
                    if (lastFinalSpawnTick != 0) {
                        check(tick == lastFinalSpawnTick + 1, "final wave spawns every tick");
                    }
                    lastFinalSpawnTick = tick;
                }
            }
        }
        check(game.wave() == 9 && lastSpawnWave == 9, "wave nine holds until the match ends");
        check(game.eliteSummon(10).success(), "stage-nine elite summon");
        var enemy = game.lane(20).monsters;
        var elite = enemy.get(enemy.size() - 1);
        check(elite.maxHp == 210 && elite.speed < previousSpeed, "elite scales with stage and stays slower");
    }

    private static void checkSmallBoardCannotReachFinalWave() {
        DiceGame dice = new DiceGame(10, 20, new ZeroRandom());
        MonsterGame game = new MonsterGame(dice, new ZeroRandom());
        for (var field : dice.fields()) {
            for (int cell = 0; cell < 3; cell++) {
                field.cells[cell] = new DiceGame.Dice("RAPID", 1);
            }
        }
        for (int tick = 0; tick < 500 && !game.finished(); tick++) game.tick();
        check(game.finished() && game.wave() < 9, "three rapid dice alone cannot reach the final wave");
    }

    public static void main(String[] args) {
        DiceGame dice = new DiceGame(10, 20, new ZeroRandom());
        MonsterGame game = new MonsterGame(dice, new ZeroRandom());
        check(game.lane(10).hp == 3 && game.lane(20).hp == 3, "initial three-heart HP");
        check(game.lane(999) == null, "nonparticipant");
        check(game.eliteSummon(999).error.equals("PLAYER_NOT_IN_GAME"), "outsider cannot summon");
        check(game.eliteSummon(10).success(), "first elite");
        check(dice.player(10).sp == 60 && dice.player(20).sp == 100, "only summoner pays");
        check(game.lane(20).monsters.size() == 1 && game.lane(10).monsters.isEmpty(), "opponent lane");
        MonsterGame.Monster elite = game.lane(20).monsters.get(0);
        check(elite.type.equals("ELITE") && elite.hp == 27 && elite.maxHp == 27,
                "wave-one elite has three times basic monster HP");
        check(game.eliteSummon(10).error.equals("ELITE_COOLDOWN"), "cooldown");
        game.tick();
        check(game.lane(10).monsters.size() == 1, "automatic basic spawn");
        check(elite.position > 0 && elite.position < game.lane(10).monsters.get(0).position,
                "elite moves more slowly than the basic monster");
        check(game.states().get(0).startsWith("/MONSTER_STATE 10 3 1 1 9 "), "state encoding");
        for (int i = 0; i < 9; i++) game.tick();
        check(game.eliteSummon(10).success(), "cooldown expired");
        check(dice.player(10).sp == 20, "second elite SP");
        check(game.eliteSummon(10).error.equals("ELITE_COOLDOWN"), "second cooldown");
        for (int i = 0; i < 5; i++) game.tick();
        check(game.wave() == 1, "time alone does not advance the wave");
        check(game.lane(10).hp == 1, "leaked monsters damage HP");
        check(game.lane(20).hp == 1, "opponent monsters damage HP");
        for (int i = 0; i < 200 && !game.finished(); i++) game.tick();
        check(game.finished(), "eventual ending");
        check(game.winnerId() == 0 || game.winnerId() == 10 || game.winnerId() == 20, "valid winner");
        checkServerCombat();
        checkWaveProgression();
        checkSmallBoardCannotReachFinalWave();
        System.out.println("PASS: MonsterGame wave, elite, HP, serialization, ending");
    }
}
