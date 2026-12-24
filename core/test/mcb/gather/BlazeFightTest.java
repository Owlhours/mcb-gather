package mcb.gather;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * {@link BlazeFight} against made-up blazes that follow the game's code (26.2: Blaze, BlazeAttackGoal, HurtByTargetGoal, NearestAttackableTargetGoal,
 * MoveControl, BaseSpawner, SmallFireball, FireBlock), in a room of blocks on the platform of a fortress (NetherFortressPieces.MonsterThrone).
 *
 * <p>Where the game was not followed to the letter, the choice is the one worse for the bot:
 * a blaze outside the room counts for the spawner's six for ever; a ball flies through other blazes; the swing needs a free ray to the blaze both as
 * the client sees it and as the server has it, within 3 blocks both times (the server really allows more and does not look at walls); the shield
 * takes a tick to be put down before a hit or a fire is put out, and both cost the sword its strength; the player walks a little slower than
 * he can; food heals 1 in 80 ticks, no more; a rod in a fire is gone at once. Not modelled, and it may be worse than here: blazes that
 * climb on blocks, the player being pushed, the head's turning speed, other mobs, wear of the sword and the shield, the building of the room.
 */
class BlazeFightTest {
    /** What is changed from run to run. {@code lag}: ticks each way; {@code hurt}: the difficulty's factor; {@code blind}: one charge in so many is not seen;
     *  {@code shield}, {@code slabs}: false to see what it is like without. */
    record Rules(int lag, double hurt, int blind, boolean shield, boolean slabs, EnumSet<Fix> fix, double armour, int food, float saturation, int turn) {
        Rules(int lag, double hurt, int blind, boolean shield, boolean slabs) { this(lag, hurt, blind, shield, slabs, EnumSet.noneOf(Fix.class), 0.5, 20, 5, 360); }
        boolean is(Fix f) { return fix.contains(f); }
        Rules with(EnumSet<Fix> f) { return new Rules(lag, hurt, blind, shield, slabs, f, armour, food, saturation, turn); }
        Rules armour(double a) { return new Rules(lag, hurt, blind, shield, slabs, fix, a, food, saturation, turn); }
        Rules food(int f, float s) { return new Rules(lag, hurt, blind, shield, slabs, fix, armour, f, s, turn); }
        Rules turn(int t) { return new Rules(lag, hurt, blind, shield, slabs, fix, armour, food, saturation, t); }
    }
    /** What the first simulation had otherwise than 26.2, each to be switched on alone. */
    enum Fix {
        /** FoodData.tick: healing costs 6 exhaustion a heart half, none under 18 food, faster while 20 and saturated. */ FOOD,
        /** The caller eats (32 ticks standing, out of sight) when it has fallen under 18: 6 food, 0.6. */ EAT,
        /** BlocksAttacks.ItemDamageFunction(3, 1, 1), durability 336. */ WEAR,
        /** The caller puts a new shield into the hand 20 ticks after one broke. */ SPARE,
        /** ServerEntity.sendChanges: a place every 3 ticks (or needsSync), InterpolationHandler: 3 ticks to get there. */ LERP,
        /** LivingEntity.dealDefaultKnockback on the player; blockedByItem on the blaze. */ KNOCK,
        /** ServerGamePacketListenerImpl: the pose changes in the player's own tick, after the blazes'; an attack comes before the new place and look. */ POSE,
        /** MoveControl.tick: turns by 90 degrees at most and walks where it faces. */ YAW,
        /** handleAttack: 3 + 3 blocks to the box, no look at walls. */ RANGE,
        /** checkSpawnObstruction: not into another blaze or the player. */ OBSTRUCT,
        /** ProjectileUtil.computeMargin, and blazes in the way of a ball stop it. */ BALL
    }
    static final EnumSet<Fix> KINDER = EnumSet.of(Fix.FOOD, Fix.WEAR, Fix.LERP, Fix.KNOCK, Fix.POSE, Fix.YAW), ALL = EnumSet.complementOf(EnumSet.of(Fix.EAT, Fix.SPARE)), CARE = EnumSet.allOf(Fix.class);
    static final Rules NORMAL = new Rules(2, 1, 0, true, true);

    static final class B {
        int born, sentAt, seq, id, attack, step, lastSeen, stepUp, burn, hurtAgo = 1000, unseen, memory, strolling;
        double x, y, z, vx, vy, vz, health = 20, up, wx, wz, sx, sz, yaw, px, py, pz;
        boolean sync, lit, ground, target, attacking, hurtNew, move, hidden;
        /** 0: no target goal runs, 1: it was hit, 2: it saw the player. */
        int goal;
        B copy() { B b = new B(); b.id = id; b.x = x; b.y = y; b.z = z; b.px = px; b.py = py; b.pz = pz; b.seq = seq; b.lit = lit && !hidden; return b; }
    }
    static final class Shot { B by; double x, y, z, vx, vy, vz, ax, ay, az; int age; }
    static final class Rod { double x, y, z; int age; }
    static final class Fire { int a, c, age, next; }
    /** What the player's client tells the server in a tick. */
    record Sent(double x, double y, double z, boolean sneak, boolean shield, double lookX, double lookZ, int hit, int[] douse) { }
    /** What it knows of the server. */
    record Seen(List<B> bs, List<BlazeFight.Ball> balls, List<double[]> rods, List<double[]> fires, double health, double[] knock) { }

    /** The blocks: a -5..3, c -3..3, y -1..3; 1 a full one, 2 an upper half. The spawner stands at 0 0 0. */
    static final class World {
        final int[][][] at = new int[11][7][9];
        final int roof;
        int full, slabs;

        World(int roof) {
            this.roof = roof;
            // the platform: its floor, the wall of one brick around, two in the corners by the stairs
            for (int a = -2; a <= 2; a++) for (int c = -2; c <= 2; c++) set(a, -1, c, 1);
            for (int a = -2; a <= 3; a++) { set(a, 0, -3, 1); set(a, 0, 3, 1); }
            for (int c = -2; c <= 2; c++) set(3, 0, c, 1);
            for (int a = -3; a <= -2; a++) { set(a, 0, -2, 1); set(a, 0, 2, 1); }
            set(0, 0, 0, 1);
            // what the bot builds (the fences over the wall are taken away first)
            for (int y = 1; y < roof; y++) {
                for (int a = -2; a <= 2; a++) { put(a, y, -3); put(a, y, 3); }
                for (int c = -2; c <= 2; c++) put(3, y, c);
                put(-3, y, -2); put(-3, y, 2);
                for (int c = -1; c <= 1; c++) if (y > 1) put(-3, y, c);
            }
            for (int c = -1; c <= 1; c++) {
                put(-3, -1, c); put(-4, -1, c);   // (over the stairs)
                set(-3, 1, c, 2); slabs++;
                put(-5, 0, c); put(-5, 1, c); put(-4, 2, c);
            }
            for (int c = -3; c <= 3; c += 6) { put(-3, 0, c); put(-3, 1, c); put(3, 1, c); }   // (the corners: or blazes come into being there, and count)
            for (int c = -2; c <= 2; c += 4) { put(-4, 0, c); put(-4, 1, c); }
            for (int a = -2; a <= 2; a++) for (int c = -2; c <= 2; c++) put(a, roof, c);
        }
        void set(int a, int y, int c, int what) { at[a + 6][y + 2][c + 4] = what; }
        void put(int a, int y, int c) { if (get(a, y, c) != 0) throw new IllegalStateException(a + " " + y + " " + c); set(a, y, c, 1); full++; }
        int get(int a, int y, int c) { return a < -6 || a > 4 || y < -2 || y > 4 || c < -4 || c > 4 ? 0 : at[a + 6][y + 2][c + 4]; }

        /** Whether a box with its feet there touches no block. */
        boolean fits(double x, double y, double z, double half, double high) {
            double e = 1e-7;
            for (int a = mid(x - half + e); a <= mid(x + half - e); a++) for (int c = mid(z - half + e); c <= mid(z + half - e); c++)
                for (int k = (int) Math.floor(y + e); k <= (int) Math.floor(y + high - e); k++) {
                    int w = get(a, k, c);
                    if (w == 1 || w == 2 && y + high > k + 0.5 + e) return false;
                }
            return true;
        }
        static int mid(double v) { return (int) Math.floor(v + 0.5); }

        /** How far along the way from one point to another the first block is, 0 to 1; 2: none. */
        double clip(double x, double y, double z, double tx, double ty, double tz) {
            double first = 2;
            for (int a = mid(Math.min(x, tx)); a <= mid(Math.max(x, tx)); a++) for (int c = mid(Math.min(z, tz)); c <= mid(Math.max(z, tz)); c++)
                for (int k = (int) Math.floor(Math.min(y, ty)); k <= (int) Math.floor(Math.max(y, ty)); k++) {
                    int w = get(a, k, c);
                    if (w != 0) first = Math.min(first, box(x, y, z, tx, ty, tz, a - 0.5, k + (w == 2 ? 0.5 : 0), c - 0.5, a + 0.5, k + 1, c + 0.5));
                }
            return first;
        }
        boolean free(double x, double y, double z, double tx, double ty, double tz) { return clip(x, y, z, tx, ty, tz) > 1; }
    }

    static double box(double x, double y, double z, double tx, double ty, double tz, double... b) {
        double[] o = {x, y, z}, d = {tx - x, ty - y, tz - z};
        double from = 0, to = 1;
        for (int k = 0; k < 3; k++) {
            if (Math.abs(d[k]) < 1e-12) { if (o[k] <= b[k] || o[k] >= b[k + 3]) return 2; continue; }
            double u = (b[k] - o[k]) / d[k], v = (b[k + 3] - o[k]) / d[k];
            from = Math.max(from, Math.min(u, v));
            to = Math.min(to, Math.max(u, v));
        }
        return from < to ? from : 2;
    }

    static final class Sim {
        final Random r;
        final World w;
        final Rules rules;
        final boolean spawner;
        final int turn;
        final BlazeFight f;
        final List<B> bs = new ArrayList<>();
        final List<Shot> shots = new ArrayList<>();
        final List<Rod> rods = new ArrayList<>();
        final List<Fire> fires = new ArrayList<>();
        int t, ids, kills, got, lost, spawnIn = 20, outside;
        // the player as the server has him
        double x = BlazeFight.STAND, z = 0, lookX = 1, lookZ = 0, health = 20, lowest = 20;
        boolean sneak;
        int shieldT, fireT, invulT, blocked, hits, shotsFired, guests;
        double byBall, byHand, byFire;
        double y;
        int broken, food, healT, wear, brokeAt, eatT, eaten;
        float saturation, exhaustion;
        double[] knock;
        boolean nextSneak;
        String killer = "";
        // and as his client has him
        double cx = x, cz = z, cy, vx, vz, vy, clx = 1, clz;
        final Map<Integer, B> views = new HashMap<>();
        boolean cSneak, cShield;
        int coolT, goT;
        final ArrayDeque<Sent> up = new ArrayDeque<>();
        final ArrayDeque<Seen> down = new ArrayDeque<>();

        Sim(long seed, int roof, boolean spawner, int first, Rules rules) {
            r = new Random(seed); w = new World(roof);
            if (!rules.slabs) for (int c = -1; c <= 1; c++) w.set(-3, 1, c, 0); this.spawner = spawner; this.rules = rules; food = rules.food; saturation = rules.saturation;
            turn = (int) (seed & 3);
            f = new BlazeFight(new BlazeFight.Room(100, 64, -50, new int[] {1, 0, -1, 0}[turn], new int[] {0, 1, 0, -1}[turn]));
            while (bs.size() < first) spawn(false);
        }
        double wx(double a, double c) { return 100 + new double[] {a, -c, -a, c}[turn]; }
        double wz(double a, double c) { return -50 + new double[] {c, a, -c, -a}[turn]; }
        double la(double x, double z) { x -= 100; z += 50; return new double[] {x, z, -x, -z}[turn]; }
        double lc(double x, double z) { x -= 100; z += 50; return new double[] {z, -x, -z, x}[turn]; }

        double tri() { return r.nextDouble() - r.nextDouble(); }

        boolean spawn(boolean anywhere) {
            B b = new B();
            b.x = tri() * 4; b.z = tri() * 4; b.y = r.nextInt(3) - 1;
            if (!w.fits(b.x, b.y, b.z, 0.3, 1.8)) return false;
            if (rules.is(Fix.OBSTRUCT)) {
                for (B o : bs) if (Math.abs(o.x - b.x) < 0.6 && Math.abs(o.z - b.z) < 0.6 && Math.abs(o.y - b.y) < 1.8) return false;
                if (Math.abs(x - b.x) < 0.6 && Math.abs(z - b.z) < 0.6 && b.y > -1.8 && b.y < 1.8) return false;
            }
            boolean in = Math.abs(b.x) < 2.6 && Math.abs(b.z) < 2.6 && b.y >= 0 && b.y < w.roof, cell = b.x > -4.5 && b.x < -3.5 && Math.abs(b.z) < 1.5 && b.y == 0;
            if (!in && !anywhere) return false;
            if (!in && !cell) { outside++; return true; }
            if (cell) guests++;
            b.id = ids++;
            b.up = 0.5 + 6.891 * tri();
            b.stepUp = 100;
            b.born = t; b.px = b.x; b.py = b.y; b.pz = b.z; b.yaw = r.nextDouble() * 2 * Math.PI;
            bs.add(b);
            return true;
        }

        void tick() {
            t++;
            if (spawner && --spawnIn <= 0) {
                boolean some = false;
                for (int i = 0; i < 4; i++) {
                    if (bs.size() + outside >= 6) { some = true; break; }
                    some |= spawn(true);
                }
                if (some) spawnIn = 200 + r.nextInt(600);   // (else it tries again in the next tick)
            }
            if (up.size() >= rules.lag) server(up.poll());
            if (rules.is(Fix.LERP)) for (B b : bs) if ((t - b.born) % 3 == 0 || b.sync) {   // (the chunk map sends before the entities tick)
                b.sync = false;
                if (b.px != b.x || b.py != b.y || b.pz != b.z) { b.seq++; b.px = b.x; b.py = b.y; b.pz = b.z; }
            }
            for (B b : List.copyOf(bs)) blaze(b);
            shots.removeIf(this::fly);
            if (rules.is(Fix.POSE)) sneak = nextSneak;
            burn();
            rods.removeIf(o -> {
                if (++o.age > 6000) { lost++; return true; }
                if (Math.abs(o.x - x) < 1.3 && Math.abs(o.z - z) < 1.3 && o.y < (sneak ? 2 : 2.3)) { got++; return true; }
                return false;
            });
            invulT--;
            if (fireT > 0 && --fireT % 20 == 0) harm(1, "fire");
            if (brokeAt > 0) shieldT = 0;
            if (rules.is(Fix.SPARE) && brokeAt > 0 && t > brokeAt + 20) { brokeAt = 0; wear = 0; broken++; }
            if (rules.is(Fix.FOOD)) eatAndHeal();
            else if (t % 80 == 0 && health > 0) health = Math.min(20, health + 1);
            lowest = Math.min(lowest, health);

            List<B> seen = new ArrayList<>();
            for (B b : bs) seen.add(b.copy());
            List<BlazeFight.Ball> balls = new ArrayList<>();
            for (Shot s : shots) balls.add(new BlazeFight.Ball(wx(s.x, s.z), 64 + s.y, wz(s.x, s.z), wx(s.vx, s.vz) - 100, s.vy, wz(s.vx, s.vz) + 50));
            List<double[]> lying = new ArrayList<>();
            for (Rod o : rods) lying.add(new double[] {wx(o.x, o.z), 64 + o.y, wz(o.x, o.z)});
            List<double[]> burning = new ArrayList<>();
            for (Fire o : fires) burning.add(new double[] {wx(o.a, o.c), 64, wz(o.a, o.c)});
            down.add(new Seen(seen, balls, lying, burning, health, knock));
            knock = null;
            if (down.size() > rules.lag) client(down.poll());
        }

        /** FoodData.tick. */
        void eatAndHeal() {
            if (exhaustion > 4) { exhaustion -= 4; if (saturation > 0) saturation = Math.max(saturation - 1, 0); else food = Math.max(food - 1, 0); }
            boolean hurt = health > 0 && health < 20;
            if (saturation > 0 && hurt && food >= 20) {
                if (++healT >= 10) { float f = Math.min(saturation, 6); health = Math.min(20, health + f / 6); exhaustion += f; healT = 0; }
            } else if (food >= 18 && hurt) {
                if (++healT >= 80) { health = Math.min(20, health + 1); exhaustion += 6; healT = 0; }
            } else healT = 0;
        }
        void server(Sent s) {
            if (rules.is(Fix.POSE)) strike(s);
            x = s.x; y = s.y; z = s.z; lookX = s.lookX; lookZ = s.lookZ;
            if (rules.is(Fix.POSE)) nextSneak = s.sneak; else sneak = s.sneak;
            shieldT = s.shield ? shieldT + 1 : 0;
            if (s.douse != null) fires.removeIf(o -> o.a == s.douse[0] && o.c == s.douse[1]);
            if (!rules.is(Fix.POSE)) strike(s);
        }
        void strike(Sent s) {
            if (s.hit < 0) return;
            for (B b : bs) if (b.id == s.hit && reach(b, 3)) {
                hits++;
                exhaustion += 0.1f;
                struck(b, 6);
                for (B o : bs) if (o != b && Math.abs(o.x - b.x) < 1.6 && Math.abs(o.z - b.z) < 1.6 && Math.abs(o.y - b.y) < 2 && Math.hypot(o.x - x, o.z - z) < 3) struck(o, 1);   // (the sweep)
            }
            bs.removeIf(b -> {
                if (b.health > 0) return false;
                kills++;
                if (r.nextBoolean()) {
                    Rod o = new Rod();
                    double dx = tri(), dz = tri();
                    o.x = b.x; o.z = b.z;
                    if (w.fits(b.x + dx, b.y, b.z, 0.125, 0.25)) o.x += dx;
                    if (w.fits(o.x, b.y, b.z + dz, 0.125, 0.25)) o.z += dz;
                    o.y = w.get(World.mid(o.x), 0, World.mid(o.z)) == 1 ? 1 : 0;
                    rods.add(o);
                }
                return true;
            });
        }
        /** Whether some point of it is within so many blocks of the eyes with nothing in between. */
        boolean reach(B b, double far) {
            double eye = eye();
            if (rules.is(Fix.RANGE)) {
                double dx = Math.max(0, Math.abs(b.x - x) - 0.3), dz = Math.max(0, Math.abs(b.z - z) - 0.3), dy = Math.max(0, Math.max(b.y - eye, eye - b.y - 1.8));
                return dx * dx + dy * dy + dz * dz <= 36;
            }
            for (double h = 0; h <= 1.8; h += 0.1) for (double s = -0.29; s < 0.3; s += 0.145) for (double q = -0.29; q < 0.3; q += 0.58) {
                double px = b.x + q, py = b.y + h, pz = b.z + s;
                if ((px - x) * (px - x) + (py - eye) * (py - eye) + (pz - z) * (pz - z) <= far * far && w.free(x, eye, z, px, py, pz)) return true;
            }
            return false;
        }
        void struck(B b, double n) {
            b.health -= n;
            double l = Math.max(1e-6, Math.hypot(lookX, lookZ));
            b.vx = b.vx / 2 + lookX / l * 0.4; b.vz = b.vz / 2 + lookZ / l * 0.4;
            b.vy = b.ground ? Math.min(0.4, b.vy / 2 + 0.4) : b.vy;
            b.hurtNew = true; b.hurtAgo = 0; b.sync = true;
        }

        double eye() { return y + (sneak ? 1.27 : 1.62); }
        boolean sees(B b) { return w.free(b.x, b.y + 1.53, b.z, x, eye(), z); }

        /** Blaze.aiStep and what is under it. */
        void blaze(B b) {
            if (!b.ground && b.vy < 0) b.vy *= 0.6;
            b.hurtAgo++;
            boolean sees = sees(b);
            b.move = false;
            if ((t + b.id) % 2 == 0) {
                // what it is after
                if (b.goal != 0) {
                    if (sees) b.unseen = 0; else b.unseen++;
                    if (b.unseen > b.memory / 2) { b.goal = 0; b.target = false; }
                }
                if (b.goal != 1 && b.hurtNew && b.hurtAgo < 100) {
                    b.goal = 1; b.memory = 300; b.unseen = 0; b.target = true; b.hurtNew = false;
                    for (B o : bs) o.target = true;   // (it calls the others)
                }
                if (b.goal == 0 && sees && r.nextInt(5) == 0) { b.goal = 2; b.memory = 60; b.unseen = 0; b.target = true; }
                // what it does
                if (b.attacking && !b.target) { b.attacking = false; b.lit = false; b.lastSeen = 0; }
                if (!b.attacking && b.target) { b.attacking = true; b.step = 0; b.strolling = 0; }
                if (!b.attacking && b.strolling == 0 && r.nextInt(60) == 0) { b.strolling = 200; b.sx = r.nextInt(5) - 2; b.sz = r.nextInt(5) - 2; }
            }
            if (b.attacking) attack(b, sees);
            else if (b.strolling > 0) {
                b.strolling--;
                if (Math.hypot(b.sx - b.x, b.sz - b.z) < 0.4) b.strolling = 0;
                else { b.wx = b.sx; b.wz = b.sz; b.move = true; }
            }
            if (--b.stepUp <= 0) { b.stepUp = 100; b.up = 0.5 + 6.891 * tri(); }
            if (b.target && eye() > b.y + 1.53 + b.up) { b.vy += (0.3 - b.vy) * 0.3; b.sync = true; }
            if (b.move) {
                double dx = b.wx - b.x, dz = b.wz - b.z, l = Math.hypot(dx, dz), v = 0.23 * 0.98 * (b.ground ? 0.23 : 0.02);
                if (rules.is(Fix.YAW) && l > 5e-4) {
                    double turn = Math.IEEEremainder(Math.atan2(dz, dx) - b.yaw, 2 * Math.PI);
                    b.yaw += Math.max(-Math.PI / 2, Math.min(Math.PI / 2, turn));
                    b.vx += Math.cos(b.yaw) * v; b.vz += Math.sin(b.yaw) * v;
                } else if (l > 5e-4) { b.vx += dx / l * v; b.vz += dz / l * v; }
            }
            for (B o : bs) if (o != b && Math.abs(o.x - b.x) < 0.6 && Math.abs(o.z - b.z) < 0.6 && Math.abs(o.y - b.y) < 1.8) {
                double dx = o.x - b.x, dz = o.z - b.z, l = Math.max(Math.abs(dx), Math.abs(dz));
                if (l < 0.01) continue;
                l = Math.sqrt(l);
                double q = 0.05 * Math.min(1, 1 / l) / l;
                b.vx -= dx * q; b.vz -= dz * q; o.vx += dx * q; o.vz += dz * q;
            }
            boolean was = b.ground;
            double ny = slide(b.x, b.y, b.z, 1, b.vy);
            b.ground = b.vy < 0 && ny > b.y + b.vy + 1e-9;
            if (ny != b.y + b.vy) b.vy = 0;
            b.y = ny;
            double nx = slide(b.x, b.y, b.z, 0, b.vx);
            if (nx != b.x + b.vx) b.vx = 0;
            b.x = nx;
            double nz = slide(b.x, b.y, b.z, 2, b.vz);
            if (nz != b.z + b.vz) b.vz = 0;
            b.z = nz;
            b.vy = (b.vy - 0.08) * 0.98;
            double drag = was ? 0.6 * 0.91 : 0.91;
            b.vx *= drag; b.vz *= drag;
        }
        /** Moves along one axis until a block is in the way. */
        double slide(double x, double y, double z, int axis, double v) {
            double from = axis == 0 ? x : axis == 1 ? y : z, lo = 0, hi = 1;
            if (fit(x, y, z, axis, from + v)) return from + v;
            for (int i = 0; i < 24; i++) { double m = (lo + hi) / 2; if (fit(x, y, z, axis, from + v * m)) lo = m; else hi = m; }
            double at = from + v * lo;
            if (axis == 1 && Math.abs(at - Math.rint(at)) < 1e-4) at = Math.rint(at);
            return at;
        }
        boolean fit(double x, double y, double z, int axis, double v) { return w.fits(axis == 0 ? v : x, axis == 1 ? v : y, axis == 2 ? v : z, 0.3, 1.8); }

        /** BlazeAttackGoal.tick. */
        void attack(B b, boolean sees) {
            b.attack--;
            if (sees) b.lastSeen = 0; else b.lastSeen++;
            double d = Math.sqrt((b.x - x) * (b.x - x) + (b.y - y) * (b.y - y) + (b.z - z) * (b.z - z));
            if (d < 2) {
                if (!sees) return;
                if (b.attack <= 0) { b.attack = 20; hurt(6, b.x, b.z, "hand", x - b.x, z - b.z, b); }
                b.wx = x; b.wz = z; b.move = true;
            } else if (sees) {
                if (b.attack > 0) return;
                b.step++;
                if (b.step == 1) { b.attack = 60; b.lit = true; b.hidden = rules.blind > 0 && r.nextInt(rules.blind) == 0; }
                else if (b.step <= 4) { b.attack = 6; shoot(b, d); }
                else { b.attack = 100; b.step = 0; b.lit = false; }
            } else if (b.lastSeen < 5) { b.wx = x; b.wz = z; b.move = true; }
        }
        void shoot(B b, double d) {
            shotsFired++;
            double sp = Math.sqrt(d) * 0.5 * 2.297;
            Shot s = new Shot();
            double dx = x - b.x + sp * tri(), dy = y + (sneak ? 0.75 : 0.9) - b.y - 0.9, dz = z - b.z + sp * tri(), l = Math.sqrt(dx * dx + dy * dy + dz * dz);
            s.by = b;
            s.x = b.x; s.y = b.y + 1.4; s.z = b.z;
            s.ax = dx / l * 0.1; s.ay = dy / l * 0.1; s.az = dz / l * 0.1;
            s.vx = s.ax; s.vy = s.ay; s.vz = s.az;
            shots.add(s);
        }
        /** AbstractHurtingProjectile.tick; true: it is spent. */
        boolean fly(Shot s) {
            s.vx = (s.vx + s.ax) * 0.95; s.vy = (s.vy + s.ay) * 0.95; s.vz = (s.vz + s.az) * 0.95;
            double tx = s.x + s.vx, ty = s.y + s.vy, tz = s.z + s.vz;
            double wall = w.clip(s.x, s.y, s.z, tx, ty, tz), m = rules.is(Fix.BALL) ? Math.max(0, Math.min(0.3, (s.age - 1) / 20.0)) : 0.3,
                me = box(s.x, s.y, s.z, tx, ty, tz, x - 0.3 - m, y - m, z - 0.3 - m, x + 0.3 + m, y + (sneak ? 1.5 : 1.8) + m, z + 0.3 + m);
            if (rules.is(Fix.BALL)) for (B o : bs) if (o != s.by) {
                double at = box(s.x, s.y, s.z, tx, ty, tz, o.x - 0.3 - m, o.y - m, o.z - 0.3 - m, o.x + 0.3 + m, o.y + 1.8 + m, o.z + 0.3 + m);
                if (at > 0 && at <= 1 && at < wall && at < me) return true;
            }
            if (me <= 1 && me <= wall) {
                if (rules.is(Fix.KNOCK)) hurt(5, s.x + s.vx * me, s.z + s.vz * me, "ball", s.vx, s.vz, null); else hurt(5, s.x, s.z, "ball", 0, 0, null);
                return true;
            }
            if (wall <= 1) {
                // it sets the block before the one it hit on fire, if that has a floor
                double q = Math.max(0, wall - 1e-3);
                int a = World.mid(s.x + s.vx * q), k = (int) Math.floor(s.y + s.vy * q), c = World.mid(s.z + s.vz * q);
                if (k == 0 && w.get(a, 0, c) == 0 && w.get(a, -1, c) == 1 && fires.stream().noneMatch(o -> o.a == a && o.c == c)) {
                    Fire o = new Fire();
                    o.a = a; o.c = c; o.next = 30 + r.nextInt(10);
                    fires.add(o);
                }
                return true;
            }
            s.x = tx; s.y = ty; s.z = tz;
            return ++s.age > 200;
        }
        void burn() {
            fires.removeIf(o -> {
                if (--o.next > 0) return false;
                o.next = 30 + r.nextInt(10);
                int was = o.age;
                o.age += r.nextInt(3) / 2;
                return was > 3;
            });
            for (Fire o : fires) {
                if (Math.abs(o.a - x) < 0.8 && Math.abs(o.c - z) < 0.8) { fireT = Math.max(fireT, 160); if (invulT <= 0) { invulT = 10; harm(1, "fire"); } }
                rods.removeIf(q -> { if (World.mid(q.x) == o.a && World.mid(q.z) == o.c) { lost++; return true; } return false; });
            }
        }

        /** Iron armour halves it; a blocked hit does nothing, and sets nothing on fire. */
        void hurt(double n, double fx, double fz, String by, double kx, double kz, B from) {
            double dx = fx - x, dz = fz - z, l = Math.hypot(dx, dz);
            if (rules.shield && shieldT > 5 && l > 0.01 && (dx * lookX + dz * lookZ) / l > 0 && brokeAt == 0) {
                blocked++;
                if (rules.is(Fix.WEAR) && (wear += 1 + (int) (n * rules.hurt)) >= 336) brokeAt = t;
                if (rules.is(Fix.KNOCK) && from != null) {
                    double k = Math.max(1e-6, Math.hypot(kx, kz));
                    from.vx = from.vx / 2 - kx / k * 0.5; from.vz = from.vz / 2 - kz / k * 0.5; from.sync = true;
                    if (from.ground) from.vy = Math.min(0.4, from.vy / 2 + 0.5);
                }
                return;
            }
            if (by.equals("ball")) fireT = Math.max(fireT, 100);
            if (invulT > 0) return;
            invulT = 10;
            exhaustion += 0.1f;
            harm(n * rules.hurt * rules.armour, by);
            if (rules.is(Fix.KNOCK)) { double k = Math.max(1e-6, Math.hypot(kx, kz)); knock = new double[] {kx / k * 0.4, 0.36, kz / k * 0.4}; }
        }
        void harm(double n, String by) {
            if (health > 0 && health - n <= 0) killer = by;
            health -= n;
            switch (by) { case "ball" -> byBall += n; case "hand" -> byHand += n; default -> byFire += n; }
        }

        /** The player's client: what it knows is old, its own place is not. */
        void client(Seen s) {
            List<BlazeFight.Blaze> seen = new ArrayList<>();
            if (rules.is(Fix.LERP)) for (B b : s.bs) {
                B v = views.computeIfAbsent(b.id, i -> { B n = b.copy(); n.x = b.px; n.y = b.py; n.z = b.pz; return n; });
                if (v.seq != b.seq) { v.seq = b.seq; v.step = 3; v.px = b.px; v.py = b.py; v.pz = b.pz; }
                if (v.step > 0) { v.x += (v.px - v.x) / v.step; v.y += (v.py - v.y) / v.step; v.z += (v.pz - v.z) / v.step; v.step--; }
                b.x = v.x; b.y = v.y; b.z = v.z;
            }
            if (s.knock != null) { vx = s.knock[0]; vy = s.knock[1]; vz = s.knock[2]; }
            for (B b : s.bs) seen.add(new BlazeFight.Blaze(b.id, wx(b.x, b.z), 64 + b.y, wz(b.x, b.z), b.lit));
            coolT--;
            BlazeFight.Act a = f.tick(new BlazeFight.Me(wx(cx, cz), 64 + cy, wz(cx, cz), (float) s.health, coolT <= 0), seen, s.balls, s.rods, s.fires);
            if (rules.is(Fix.EAT) && food < 18 && (eatT > 0 || a.what() == BlazeFight.Do.WAIT && !a.sneak())) {   // (the caller's doing: nothing else goes on meanwhile)
                a = new BlazeFight.Act(BlazeFight.Do.WAIT, a.sneak(), a.target(), a.lookX(), a.lookY(), a.lookZ(), a.goX(), a.goZ());
                if (++eatT >= 34) { eatT = 0; eaten++; food = Math.min(20, food + 6); saturation = Math.min(food, saturation + 7.2f); }
            }
            double lx = la(a.lookX(), a.lookZ()) - cx, ly = a.lookY() - 64, lz = lc(a.lookX(), a.lookZ()) - cz, ll = Math.hypot(lx, lz);
            if (ll < 0.05) { lx = 1; lz = 0; ll = 1; }
            boolean facing = true;
            if (rules.turn < 360) {   // (how fast the caller turns the head)
                double was = Math.atan2(clz, clx), by = Math.IEEEremainder(Math.atan2(lz, lx) - was, 2 * Math.PI), most = Math.toRadians(rules.turn);
                facing = Math.abs(by) <= most;
                double to = was + Math.max(-most, Math.min(most, by));
                clx = Math.cos(to); clz = Math.sin(to);
                if (!facing) { lx = clx * ll; lz = clz * ll; }
            }
            cSneak = a.sneak() || !w.fits(cx, cy, cz, 0.3, 1.8);
            int hit = -1;
            boolean shield = a.what() == BlazeFight.Do.SHIELD;
            if (a.what() == BlazeFight.Do.HIT && !cShield && facing) {
                coolT = 13;
                // the first blaze on the line of sight, if no block comes before it
                double eye = cy + (cSneak ? 1.27 : 1.62), n = 3 / Math.sqrt(lx * lx + (ly - eye) * (ly - eye) + lz * lz), ex = cx + lx * n, ey = eye + (ly - eye) * n, ez = cz + lz * n;
                double first = Math.min(1, w.clip(cx, eye, cz, ex, ey, ez));
                for (B b : s.bs) {
                    double at = box(cx, eye, cz, ex, ey, ez, b.x - 0.3, b.y, b.z - 0.3, b.x + 0.3, b.y + 1.8, b.z + 0.3);
                    if (at < first) { first = at; hit = b.id; }
                }
            }
            int[] douse = null;
            if (a.what() == BlazeFight.Do.DOUSE && !cShield) {
                coolT = 13;
                double eye = cy + (cSneak ? 1.27 : 1.62), ex = la(a.lookX(), a.lookZ()), ey = a.lookY() - 64, ez = lc(a.lookX(), a.lookZ());
                if (Math.sqrt((ex - cx) * (ex - cx) + (ey - eye) * (ey - eye) + (ez - cz) * (ez - cz)) < 4.5 && w.free(cx, eye, cz, ex, ey, ez)) douse = new int[] {World.mid(ex), World.mid(ez)};
            }
            if (a.what() == BlazeFight.Do.GO) {
                double gx = la(a.goX(), a.goZ()) - cx, gz = lc(a.goX(), a.goZ()) - cz, g = Math.hypot(gx, gz);
                // (a key is down for the whole tick, and he slides on after it)
                if (g > 0.08) { double v = (cy > 0 ? 0.02 : 0.2 * (1 - 0.546)) * (cSneak ? 0.3 : 1); vx += gx / g * v; vz += gz / g * v; }
            }
            double high = cSneak ? 1.5 : 1.8;
            double drag = cy > 0 || vy > 0 ? 0.91 : 0.546;
            if (vy != 0 || cy > 0) {
                if (cy + vy <= 0) { cy = 0; vy = 0; }
                else {
                    double step = vy;
                    while (step > 0 && !w.fits(cx, cy + step, cz, 0.3, high)) { step = step > 0.02 ? step - 0.02 : 0; vy = 0; }
                    cy += step;
                    vy = (vy - 0.08) * 0.98;
                }
            }
            if (w.fits(cx + vx, cy, cz, 0.3, high)) cx += vx; else vx = 0;
            if (w.fits(cx, cy, cz + vz, 0.3, high)) cz += vz; else vz = 0;
            vx *= drag; vz *= drag;
            cShield = shield;
            up.add(new Sent(cx, cy, cz, cSneak, shield, lx / ll, lz / ll, hit, douse));
        }
    }

    static final int RUNS = Integer.getInteger("fights", 400), LIMIT = 24000;

    record Sum(int won, int died, String line) { }

    static Sum table(String name, long from, int roof, boolean spawner, int first, Rules rules) { return table(name, from, RUNS, roof, spawner, first, rules); }

    static Sum table(String name, long from, int runs, int roof, boolean spawner, int first, Rules rules) {
        int won = 0, died = 0, ball = 0, hand = 0, fire = 0, worst = 0, guests = 0;
        long ticks = 0, shots = 0, blocked = 0, lost = 0, kills = 0, hits = 0;
        double low = 0, byBall = 0, byHand = 0, byFire = 0;
        int broke = 0, meals = 0, wearMost = 0, withGuest = 0, diedWithGuest = 0, diedOut = 0;
        long wear = 0, got = 0;
        List<Long> late = new ArrayList<>();
        for (long i = from; i < from + runs; i++) {
            Sim s = new Sim(i, roof, spawner, first, rules);
            while (s.t < LIMIT && s.health > 0 && (spawner ? s.got < 10 : s.kills < first)) s.tick();
            if (s.health <= 0) { died++; switch (s.killer) { case "ball" -> ball++; case "hand" -> hand++; default -> fire++; } }
            else if (s.t < LIMIT) won++;
            else late.add(i);
            byBall += s.byBall; byHand += s.byHand; byFire += s.byFire;
            ticks += s.t; low += s.lowest; shots += s.shotsFired; blocked += s.blocked; lost += s.lost; guests += s.guests; kills += s.kills; hits += s.hits;
            worst = Math.max(worst, s.t);
            if (s.brokeAt > 0 || s.broken > 0) broke++;
            if (s.health <= 0 && s.x > -3.5) diedOut++;
            if (s.guests > 0) { withGuest++; if (s.health <= 0) diedWithGuest++; }
            wear += s.wear + 336 * s.broken; wearMost = Math.max(wearMost, s.wear); meals += s.eaten; got += s.got;
        }
        String line = String.format("%s roof %d %s: won %d, died %d (ball %d, hand %d, fire %d) of %d, %d s (longest %d), lowest health %.1f, a fight: damage ball %.1f hand %.1f fire %.1f, %.1f shots, %.1f blocked, %.1f kills, %.1f hits, %.2f rods lost, %.2f in the cell",
            name, roof, spawner ? "spawner" : first + " blaze", won, died, ball, hand, fire, runs, ticks / runs / 20, worst / 20, low / runs, byBall / runs, byHand / runs, byFire / runs,
            shots / (double) runs, blocked / (double) runs, kills / (double) runs, hits / (double) runs, lost / (double) runs, guests / (double) runs) + (late.isEmpty() ? "" : ", out of time: " + late.size() + ", first " + late.get(0))
            + String.format("; shield wear %.0f, most %d, broken in %d; %.2f meals; %.1f rods; one in the cell in %d fights, died in %d of them; %d died outside the cell", wear / (double) runs, wearMost, broke, meals / (double) runs, got / (double) runs, withGuest, diedWithGuest, diedOut);
        System.out.println(line);
        return new Sum(won, died, line);
    }

    /** Seeds 0 on were used to find the numbers in BlazeFight, those from 10000 were not. */
    @Test void aSpawnerUnderALowRoof() {
        for (long from : new long[] {0, 10000}) {
            for (int first : new int[] {1, 3}) mostly(table("normal", from, 2, false, first, NORMAL), 97);
            mostly(table("normal", from, 2, true, 0, NORMAL), 97);
        }
    }

    /** Under a roof of 3 a blaze can stay on the spawner, unseen and out of reach, and then the fight does not end; but the bot lives. */
    @Test void underAHigherRoof() {
        for (long from : new long[] {0, 10000}) {
            for (int first : new int[] {1, 3}) assertTrue(table("normal", from, 3, false, first, NORMAL).died <= RUNS / 20);
            assertTrue(table("normal", from, 3, true, 0, NORMAL).died <= RUNS / 20);
        }
    }

    @Test void whenThingsAreWorse() {
        for (long from : new long[] {0, 10000}) {
            mostly(table("lag 4", from, 2, true, 0, new Rules(4, 1, 0, true, true)), 90);
            mostly(table("hard", from, 2, true, 0, new Rules(2, 1.5, 0, true, true)), 90);
            mostly(table("1 in 3 not seen coming", from, 2, true, 0, new Rules(2, 1, 3, true, true)), 90);
            mostly(table("all three", from, 2, true, 0, new Rules(4, 1.5, 3, true, true)), 90);
        }
    }

    /** The blazes here do kill: without the slabs over the gap they see the bot. */
    @Test void theSlabsAreWhatMatters() {
        int runs = RUNS / 4;
        assertTrue(table("no slabs", 0, runs, 2, true, 0, new Rules(2, 1, 0, true, false)).died > runs * 0.9);
        assertTrue(table("no shield", 0, runs, 2, true, 0, new Rules(2, 1, 0, false, true)).won < runs * 0.9);
    }

    @Test void theRoomIsSmallEnoughToCarry() {
        World low = new World(2), high = new World(3);
        System.out.println("roof 2: " + low.full + " cobblestone and " + low.slabs + " slabs; roof 3: " + high.full + " and " + high.slabs);
        assertTrue(low.full + low.slabs <= 192 && high.full + high.slabs <= 192);
    }

    static final Rules CHECKED = NORMAL.with(ALL);
    static void say(String name, int first, Rules r) { for (long from : new long[] {0, 10000}) table(name, from, 2, true, first, r); }

    /** Each correction alone, then those that make it harder, then all; with a caller that eats and has a second shield; then worse. */
    @Test void corrected() {
        say("as it was", 0, NORMAL);
        for (Fix f : ALL) table("only " + f, 0, 2, true, 0, NORMAL.with(EnumSet.of(f)));
        say("the harder ones", 0, NORMAL.with(KINDER));
        say("all", 0, CHECKED);
        say("all, saturation 14", 0, CHECKED.food(20, 14));
        EnumSet<Fix> eats = EnumSet.copyOf(ALL);
        eats.add(Fix.EAT);
        say("all, eats", 0, CHECKED.with(eats));
        say("all, eats, spare shield", 0, CHECKED.with(CARE));
    }
    /** Where the few deaths happen: out in the room after the rods, not in the cell and not by a blaze that came into being there. */
    @Test void whereItDies() {
        table("care, hard, lag 4, 1 in 3 unseen", 0, 2000, 2, true, 0, new Rules(4, 1.5, 3, true, true).with(CARE));
        table("care, no armour, 5 at the start", 0, 1000, 2, true, 5, CHECKED.with(CARE).armour(1));
    }
    @Test void correctedAndWorse() {
        Rules c = CHECKED.with(CARE);
        say("care, lag 4", 0, new Rules(4, 1, 0, true, true).with(CARE));
        say("care, hard", 0, new Rules(2, 1.5, 0, true, true).with(CARE));
        say("care, hard, lag 4, 1 in 3 unseen", 0, new Rules(4, 1.5, 3, true, true).with(CARE));
        say("care, 5 blazes at the start", 5, c);
        say("care, no armour", 0, c.armour(1));
        say("care, no armour, 5 at the start", 5, c.armour(1));
        say("care, head 30 a tick", 0, c.turn(30));
        say("care, head 15 a tick", 0, c.turn(15));
        say("all but eating, food 16", 0, CHECKED.food(16, 0));
    }

    /** What the whole idea rests on: no blaze in the room sees a standing player, at whatever height; it does see a sneaking one. */
    /** Beside the cell or on its roof there is a wall between; in the cell there is not. */
    @Test void behindTheCellsWallIsNoGuest() {
        var room = new BlazeFight.Room(0.5, 70, 0.5, 1, 0);
        var me = new BlazeFight.Me(0.5 + BlazeFight.STAND, 70, 0.5, 20, true);
        for (double[] at : new double[][] {{-4, 0, 2.3}, {-4, 0, -2.3}, {-4.2, 3, 0}, {-4, 0, 1.1}}) {
            var b = new BlazeFight.Blaze(7, 0.5 + at[0], 70 + at[1], 0.5 + at[2], false);
            var act = new BlazeFight(room).tick(me, List.of(b), List.of(), List.of(), List.of());
            assertEquals(Math.abs(at[2]) < 1.5 && at[1] < 2 ? BlazeFight.Do.HIT : BlazeFight.Do.WAIT, act.what(), java.util.Arrays.toString(at));
        }
    }

    /** On the room's roof it can't be pulled to the gap; without a roof it is only high up, and comes down. */
    @Test void onTheRoofItIsLeftAlone() {
        var room = new BlazeFight.Room(0.5, 70, 0.5, 1, 0);
        var me = new BlazeFight.Me(0.5 + BlazeFight.STAND, 70, 0.5, 20, true);
        var above = new BlazeFight.Blaze(7, 0.5 - 2.1, 73, 0.5, false);
        for (boolean roof : new boolean[] {false, true}) {
            var fight = new BlazeFight(room);
            if (roof) fight.roofed();
            var act = fight.tick(me, List.of(above), List.of(), List.of(), List.of());
            assertEquals(roof ? -1 : 7, act.target());
            assertEquals(roof ? BlazeFight.Do.WAIT : BlazeFight.Do.SHIELD, act.what());
        }
    }

    @Test void aStandingPlayerIsNotSeen() {
        World w = new World(3);
        int sneaking = 0;
        for (double a = -2.2; a <= 2.2; a += 0.1) for (double c = -2.2; c <= 2.2; c += 0.1) for (double y = 0; y <= 1.2; y += 0.05) {
            if (!w.fits(a, y, c, 0.3, 1.8)) continue;
            for (double side = -1.2; side <= 1.2; side += 0.3) for (double in = -4.2; in <= -3.8; in += 0.1) {
                assertFalse(w.free(a, y + 1.53, c, in, 1.62, side));
                if (y == 0 && w.free(a, 1.53, c, in, 1.27, side)) sneaking++;
            }
        }
        assertTrue(sneaking > 1000);
        assertFalse(w.fits(-3, 0, 0, 0.3, 1.8));   // (and it can't come through)
        assertTrue(w.fits(-3, 0, 0, 0.3, 1.5));
    }

    static void mostly(Sum s, int percent) {
        assertTrue(s.won >= RUNS * percent / 100, s.line);
        assertTrue(s.died <= RUNS * (100 - percent) / 100, s.line);
    }
}
