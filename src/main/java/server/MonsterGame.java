package server;

import common.Protocol;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;

final class MonsterGame {
    static final int INITIAL_HP = 3;
    static final int ELITE_COST = 40;
    static final int ELITE_COOLDOWN_TICKS = 10;
    private static final int FIRST_WAVE_KILLS = 20;
    private static final int EXTRA_KILLS_PER_WAVE = 10;
    static final int PATH_LENGTH = Protocol.MONSTER_PATH_LENGTH;
    static final int KILL_REWARD = 5;
    static final String ELITE_TYPE = "ELITE";
    static final double ELITE_SPEED = 0.45; // 일반 몹(1.0)보다 느린 이동속도
    /** 원형 범위(오라)로만 공격하는 주사위의 서버 타입 이름. DiceGame.TYPES 안의 이름과 같아야 한다. */
    static final String AURA_TYPE = "SLOW";

    private record Wave(int basicHp, double basicSpeed, int spawnIntervalMs) {}

    private static final List<Wave> WAVES = List.of(
            new Wave(9, 1.00, 2400),
            new Wave(13, 1.05, 2200),
            new Wave(18, 1.10, 2000),
            new Wave(24, 1.18, 1800),
            new Wave(31, 1.26, 1600),
            new Wave(39, 1.35, 1450),
            new Wave(48, 1.45, 1300),
            new Wave(58, 1.55, 1150),
            new Wave(70, 1.65, 1000)
    );

    static final class Monster {
        final int id;
        final String type;
        int hp;
        final int maxHp;
        double position;
        final double speed;
        final boolean elite;

        Monster(int id, String type, int hp, double speed, boolean elite) {
            this.id = id;
            this.type = type;
            this.hp = hp;
            this.maxHp = hp;
            this.position = 0.0;
            this.speed = speed;
            this.elite = elite;
        }

        String encode() {
            return String.format(Locale.US, "%d:%s:%d:%d:%.2f", id, type, hp, maxHp, position);
        }
    }

    private record Attack(Monster target, int damage, int diceMask) {}

    static final class Lane {
        final int playerId;
        int hp = INITIAL_HP;
        final List<Monster> monsters = new ArrayList<>();
        int eliteCooldown = 0;
        private Attack pendingAttack;
        /** 이번 틱에 (몬스터 id, 주사위 레벨)별로 이미 적용한 오라 피해 횟수. */
        private final Map<String, Integer> auraHits = new HashMap<>();
        Lane(int playerId) { this.playerId = playerId; }
    }

    private final DiceGame diceGame;
    private final Random random;
    private final Lane first;
    private final Lane second;
    private int tick;
    private int wave = 1;
    private int basicKillsThisWave;
    private int nextSpawnMs;
    private int nextMonsterId = 1;
    private boolean finished;
    private int winnerId = -1;

    MonsterGame(DiceGame diceGame) { this(diceGame, new Random()); }

    MonsterGame(DiceGame diceGame, Random random) {
        this.diceGame = diceGame;
        this.random = random;
        List<DiceGame.PlayerField> fields = diceGame.fields();
        first = new Lane(fields.get(0).playerId);
        second = new Lane(fields.get(1).playerId);
    }

    Lane lane(int playerId) {
        if (first.playerId == playerId) return first;
        if (second.playerId == playerId) return second;
        return null;
    }

    int wave() { return wave; }
    int tickCount() { return tick; }
    boolean finished() { return finished; }
    int winnerId() { return winnerId; }

    private Wave currentWave() {
        return WAVES.get(wave() - 1);
    }

    // 상대 필드에 엘리트 소환 (체력: 일반 몹의 3배, 이동속도: 느림)
    DiceGame.ActionResult eliteSummon(int senderId) {
        Lane sender = lane(senderId);
        if (sender == null) return DiceGame.ActionResult.error("PLAYER_NOT_IN_GAME");
        if (finished) return DiceGame.ActionResult.error("GAME_FINISHED");
        if (sender.eliteCooldown > 0) return DiceGame.ActionResult.error("ELITE_COOLDOWN");
        DiceGame.PlayerField payer = diceGame.player(senderId);
        if (payer.sp < ELITE_COST) return DiceGame.ActionResult.error("NOT_ENOUGH_SP");
        payer.sp -= ELITE_COST;
        sender.eliteCooldown = ELITE_COOLDOWN_TICKS;
        Lane opponent = sender == first ? second : first;
        int eliteHp = currentWave().basicHp() * 3;
        opponent.monsters.add(new Monster(nextMonsterId++, ELITE_TYPE, eliteHp, ELITE_SPEED, true));
        return DiceGame.ActionResult.ok();
    }

    // 1초마다 몬스터 이동 및 웨이브/스폰 갱신
    void tick() {
        if (finished) return;
        tick++;
        first.auraHits.clear();
        second.auraHits.clear();
        resolveAttack(first);
        resolveAttack(second);
        spawnWaveMonsters();
        advance(first);
        advance(second);
        if (first.eliteCooldown > 0) first.eliteCooldown--;
        if (second.eliteCooldown > 0) second.eliteCooldown--;
        if (first.hp <= 0 || second.hp <= 0) {
            finished = true;
            winnerId = first.hp <= 0 && second.hp <= 0 ? 0 : first.hp <= 0 ? second.playerId : first.playerId;
            return;
        }
        queueAttack(first);
        queueAttack(second);
    }

    private void spawnWaveMonsters() {
        nextSpawnMs -= Protocol.GAME_TICK_MS;
        if (nextSpawnMs >= 0) return;

        Wave rules = currentWave();
        spawnBasic(first, rules);
        spawnBasic(second, rules);
        nextSpawnMs += rules.spawnIntervalMs();
    }

    private int requiredKills() {
        return FIRST_WAVE_KILLS + (wave - 1) * EXTRA_KILLS_PER_WAVE;
    }

    String waveProgress() {
        int goal = wave == WAVES.size() ? 0 : requiredKills();
        return Protocol.WAVE_PROGRESS + " " + basicKillsThisWave + " " + goal;
    }

    private void rewardKill(Lane lane, Monster monster) {
        diceGame.player(lane.playerId).sp += monster.elite ? KILL_REWARD * 3 : KILL_REWARD;
        if (monster.elite || wave == WAVES.size()) return;

        if (++basicKillsThisWave == requiredKills()) {
            wave++;
            basicKillsThisWave = 0;
            nextSpawnMs = Math.min(nextSpawnMs, currentWave().spawnIntervalMs());
        }
    }

    private void spawnBasic(Lane lane, Wave rules) {
        lane.monsters.add(new Monster(nextMonsterId++, "BASIC", rules.basicHp(), rules.basicSpeed(), false));
    }

    private void queueAttack(Lane lane) {
        Monster target = null;
        for (Monster monster : lane.monsters) {
            if (target == null || monster.position > target.position) target = monster;
        }
        if (target == null) return;

        DiceGame.PlayerField field = diceGame.player(lane.playerId);
        int damage = 0;
        int diceMask = 0;
        for (int cell = 0; cell < field.cells.length; cell++) {
            DiceGame.Dice dice = field.cells[cell];
            if (dice == null) continue;
            // 범위 주사위는 총알을 쏘지 않는다. 피해는 auraHit()에서 범위 안 몬스터에게만 준다.
            if (AURA_TYPE.equals(dice.type)) continue;
            diceMask |= 1 << cell;
            int base = dice.type.equals("RAPID") ? 2 : 1;
            damage += base * dice.level;
            for (int i = 0; i < DiceGame.TYPES.length; i++) {
                if (DiceGame.TYPES[i].equals(dice.type)) damage += field.upgrades[i];
            }
        }

        if (diceMask != 0) lane.pendingAttack = new Attack(target, damage, diceMask);
    }

    private void resolveAttack(Lane lane) {
        Attack attack = lane.pendingAttack;
        lane.pendingAttack = null;
        if (attack == null) return;

        Monster target = attack.target();
        // 오라 피해로 이미 죽은 몬스터면 넘어간다 (보상 중복 지급 방지).
        if (!lane.monsters.contains(target)) return;
        target.hp -= attack.damage();
        if (target.hp <= 0) {
            lane.monsters.remove(target);
            rewardKill(lane, target);
        }
    }

    /**
     * 범위 주사위(오라) 피해. 클라이언트가 "이 레벨의 범위 주사위 원 안에 있는 몬스터 id"를 알려 주면
     * 서버가 주사위 보유 여부를 확인하고 피해량을 직접 계산해 적용한다.
     * 주사위 1개는 같은 몬스터를 1틱(1초)에 한 번만 때린다.
     * @return 몬스터 상태가 바뀌었으면 true
     */
    boolean auraHit(int playerId, int level, List<Integer> monsterIds) {
        Lane lane = lane(playerId);
        if (lane == null || finished) return false;
        DiceGame.PlayerField field = diceGame.player(playerId);
        if (field == null) return false;

        int diceCount = 0;
        for (DiceGame.Dice dice : field.cells) {
            if (dice != null && AURA_TYPE.equals(dice.type) && dice.level == level) diceCount++;
        }
        if (diceCount == 0) return false;

        int damage = level;
        for (int i = 0; i < DiceGame.TYPES.length; i++) {
            if (DiceGame.TYPES[i].equals(AURA_TYPE)) damage += field.upgrades[i];
        }

        boolean changed = false;
        for (int monsterId : monsterIds) {
            Monster target = null;
            for (Monster monster : lane.monsters) {
                if (monster.id == monsterId) { target = monster; break; }
            }
            if (target == null) continue;
            String key = monsterId + ":" + level;
            int used = lane.auraHits.getOrDefault(key, 0);
            if (used >= diceCount) continue;
            lane.auraHits.put(key, used + 1);
            target.hp -= damage;
            changed = true;
            if (target.hp <= 0) {
                lane.monsters.remove(target);
                rewardKill(lane, target);
            }
        }
        return changed;
    }

    List<String> attackEvents() {
        List<String> events = new ArrayList<>(2);
        for (Lane lane : List.of(first, second)) {
            Attack attack = lane.pendingAttack;
            if (attack != null) {
                events.add(Protocol.ATTACK + " " + lane.playerId + " " + tick + " "
                        + attack.target().id + " " + attack.diceMask());
            }
        }
        return events;
    }

    private void advance(Lane lane) {
        Iterator<Monster> iterator = lane.monsters.iterator();
        while (iterator.hasNext()) {
            Monster monster = iterator.next();
            monster.position += monster.speed;
            if (monster.position >= PATH_LENGTH) {
                lane.hp = Math.max(0, lane.hp - (monster.elite ? 3 : 1));
                iterator.remove();
            }
        }
    }

    String encode(Lane lane) {
        StringBuilder sb = new StringBuilder("/MONSTER_STATE ")
            .append(lane.playerId).append(' ').append(lane.hp).append(' ')
            .append(wave()).append(' ').append(tick).append(' ')
            .append(lane.eliteCooldown).append(' ').append(lane.monsters.size());
        for (Monster monster : lane.monsters) sb.append(' ').append(monster.encode());
        return sb.toString();
    }

    List<String> states() { return List.of(encode(first), encode(second)); }
}