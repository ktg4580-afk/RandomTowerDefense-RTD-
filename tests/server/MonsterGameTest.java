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
        check(target.hp == 5, "launch leaves HP unchanged until impact");
        check(game.attackEvents().equals(java.util.List.of("/ATTACK 10 1 " + target.id + " 1")),
                "launch identifies player, tick, target, and firing cell");
        game.tick();
        check(game.lane(10).monsters.get(0).hp == 2, "server applies level and upgrade damage");
        check(game.lane(20).monsters.get(0).hp == 5, "opponent lane remains independent");
        game.tick();
        check(game.lane(10).monsters.isEmpty(), "server removes the defeated monster");
        check(field.sp == 100 + MonsterGame.KILL_REWARD, "server grants the kill reward");
    }

    private static void checkWaveProgression() {
        DiceGame dice = new DiceGame(10, 20, new ZeroRandom());
        MonsterGame game = new MonsterGame(dice, new ZeroRandom());
        int[] expectedHp = {5, 7, 10, 13, 17, 22, 28, 35, 43};
        int[] intervals = {3, 3, 3, 2, 2, 2, 2, 2, 1};
        double previousSpeed = 0;
        for (int tick = 1; tick <= MonsterGame.WAVE_TICKS * 10; tick++) {
            game.tick();
            int stage = Math.min((tick - 1) / MonsterGame.WAVE_TICKS, 8);
            check(game.wave() == stage + 1, "stage progression and final cap");
            boolean spawn = (tick - 1) % MonsterGame.WAVE_TICKS % intervals[stage] == 0;
            var first = game.lane(10).monsters;
            var second = game.lane(20).monsters;
            check(first.size() == (spawn ? 1 : 0) && first.size() == second.size(),
                    "both lanes follow the spawn interval");
            if (spawn) {
                var monster = first.get(0);
                check(monster.maxHp == expectedHp[stage] && second.get(0).maxHp == monster.maxHp,
                        "both lanes use current stage HP");
                check(first.get(0).speed == second.get(0).speed, "both lanes use current stage speed");
                if (tick <= MonsterGame.WAVE_TICKS * 9 && (tick - 1) % MonsterGame.WAVE_TICKS == 0) {
                    check(monster.speed > previousSpeed, "later stages increase movement speed");
                    previousSpeed = monster.speed;
                }
                first.clear();
                second.clear();
            }
        }
        check(game.eliteSummon(10).success(), "stage-nine elite summon");
        var elite = game.lane(20).monsters.get(0);
        check(elite.maxHp == 129 && elite.speed < previousSpeed, "elite scales with stage and stays slower");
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
        check(elite.type.equals("ELITE") && elite.hp == 15 && elite.maxHp == 15,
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
        for (int i = 0; i < 6; i++) game.tick();
        check(game.wave() == 2, "wave increments after 15 ticks");
        check(game.lane(10).hp == 1, "leaked monsters damage HP");
        check(game.lane(20).hp == 1, "opponent monsters damage HP");
        for (int i = 0; i < 200 && !game.finished(); i++) game.tick();
        check(game.finished(), "eventual ending");
        check(game.winnerId() == 0 || game.winnerId() == 10 || game.winnerId() == 20, "valid winner");
        checkServerCombat();
        checkWaveProgression();
        System.out.println("PASS: MonsterGame wave, elite, HP, serialization, ending");
    }
}
