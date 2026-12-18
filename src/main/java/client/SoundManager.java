package client;

import javax.sound.sampled.*;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class SoundManager {

    private static final long HIT_COOLDOWN_NANOS = 45_000_000L;
    /** 효과음 하나당 미리 열어둘 Clip 개수 (동시에 겹쳐 울릴 수 있는 수) */
    private static final int POOL_SIZE = 4;

    private static final Map<String, Long> lastHitNanosByKey = new ConcurrentHashMap<>();
    private static final Map<String, SfxPool> sfxPools = new ConcurrentHashMap<>();

    private static Clip bgmClip;
    private static AudioInputStream bgmStream;
    private static boolean muted = false;

    private SoundManager() {}

    private static final String SOUND_DIR = "sounds/";
    private static final String DEFAULT_HIT_FILE = "hit.wav";
    private static final String SLOW_HIT_FILE = "slowdice_hit.wav";
    private static final float DEFAULT_HIT_GAIN_DB = -3.0f;
    /** 슬로우 피격음이 기본 피격음을 덮지 않도록 더 작게 (파일 음량에 맞게 조절) */
    private static final float SLOW_HIT_GAIN_DB = -9.0f;

    /**
     * 효과음용 Clip 풀.
     * Clip을 매번 열고 닫지 않고, 미리 열어둔 Clip을 되감아서 재사용한다.
     * (열고 닫기를 반복하면 오디오 라인이 누수되어 게임 중간에 소리가 끊길 수 있음)
     */
    private static final class SfxPool {
        private final Clip[] clips;
        private int next = 0;

        SfxPool(Clip[] clips) {
            this.clips = clips;
        }

        synchronized void play() {
            Clip target = null;
            for (Clip c : clips) {
                if (!c.isRunning()) {
                    target = c;
                    break;
                }
            }
            if (target == null) {
                target = clips[next];
                next = (next + 1) % clips.length;
            }
            target.stop();
            target.setFramePosition(0);
            target.start();
        }
    }

    /** BasicDice / RapidDice 공통 기본 피격음 (hit.wav) */
    public static void playHitSfx() {
        playSfx(DEFAULT_HIT_FILE, DEFAULT_HIT_GAIN_DB, "HIT");
    }

    /** RapidDice도 별도 파일 없이 hit.wav를 사용 */
    public static void playRapidHitSfx() {
        playHitSfx();
    }

    /** SlowDice 피격음 */
    public static void playSlowHitSfx() {
        playSfx(SLOW_HIT_FILE, SLOW_HIT_GAIN_DB, "SLOW");
    }

    public static void playHitSfxForDice(String diceType) {
        if (diceType != null && "SLOW".equalsIgnoreCase(diceType.trim())) {
            playSlowHitSfx();
        } else {
            playHitSfx();
        }
    }

    /** 게임 시작 시 한 번 호출하면 첫 재생 지연이 없다. (선택) */
    public static void preloadSfx() {
        getPool(DEFAULT_HIT_FILE, DEFAULT_HIT_GAIN_DB);
        getPool(SLOW_HIT_FILE, SLOW_HIT_GAIN_DB);
    }

    public static synchronized void playBgmLoop(String fileName, float gainDb) {
        stopBgm();
        AudioInputStream sourceStream = openAudioStream(fileName);
        if (sourceStream == null) return;

        AudioInputStream streamToOpen = sourceStream;
        try {
            streamToOpen = toPcmSigned(sourceStream);

            Clip clip = AudioSystem.getClip();
            clip.open(streamToOpen);
            applyGain(clip, gainDb);

            bgmClip = clip;
            bgmStream = streamToOpen;

            System.out.println("[SoundManager] BGM 재생 시작: " + fileName + " muted=" + muted);
            if (!muted) {
                clip.loop(Clip.LOOP_CONTINUOUSLY);
                clip.start();
            }
        } catch (LineUnavailableException | IOException | RuntimeException e) {
            System.out.println("[SoundManager] BGM 재생 실패: " + fileName + " - " + e.getMessage());
            closeQuietly(streamToOpen);
            if (streamToOpen != sourceStream) {
                closeQuietly(sourceStream);
            }
        }
    }

    public static void playSfx(String fileName, float gainDb) {
        playSfx(fileName, gainDb, fileName);
    }

    private static void playSfx(String fileName, float gainDb, String cooldownKey) {
        if (muted) return;
        long now = System.nanoTime();
        Long last = lastHitNanosByKey.get(cooldownKey);
        if (last != null && now - last < HIT_COOLDOWN_NANOS) return;
        lastHitNanosByKey.put(cooldownKey, now);

        SfxPool pool = getPool(fileName, gainDb);
        if (pool == null) return;
        try {
            pool.play();
        } catch (RuntimeException e) {
            System.out.println("[SoundManager] 효과음 재생 실패: " + fileName + " - " + e.getMessage());
        }
    }

    private static SfxPool getPool(String fileName, float gainDb) {
        String poolKey = fileName + "@" + gainDb;
        SfxPool existing = sfxPools.get(poolKey);
        if (existing != null) return existing;

        synchronized (sfxPools) {
            existing = sfxPools.get(poolKey);
            if (existing != null) return existing;
            SfxPool created = createPool(fileName, gainDb);
            if (created != null) {
                sfxPools.put(poolKey, created);
            }
            return created;
        }
    }

    private static SfxPool createPool(String fileName, float gainDb) {
        byte[] wav = loadBytes(fileName);
        if (wav == null) return null;

        try (AudioInputStream raw = AudioSystem.getAudioInputStream(
                new BufferedInputStream(new java.io.ByteArrayInputStream(wav)));
             AudioInputStream pcm = toPcmSigned(raw)) {

            AudioFormat format = pcm.getFormat();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = pcm.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            byte[] data = out.toByteArray();

            Clip[] opened = new Clip[POOL_SIZE];
            int count = 0;
            for (int i = 0; i < POOL_SIZE; i++) {
                try {
                    Clip clip = AudioSystem.getClip();
                    clip.open(format, data, 0, data.length);
                    applyGain(clip, gainDb);
                    opened[count++] = clip;
                } catch (LineUnavailableException | RuntimeException e) {
                    System.out.println("[SoundManager] 효과음 라인 열기 실패: " + fileName + " - " + e.getMessage());
                    break;
                }
            }
            if (count == 0) return null;

            Clip[] clips = new Clip[count];
            System.arraycopy(opened, 0, clips, 0, count);
            System.out.println("[SoundManager] SFX 풀 생성: " + fileName + " x" + count);
            return new SfxPool(clips);
        } catch (UnsupportedAudioFileException | IOException | RuntimeException e) {
            System.out.println("[SoundManager] 사운드 로딩 오류: " + fileName + " - " + e.getMessage());
            return null;
        }
    }

    public static synchronized void setBgmGainDb(float gainDb) {
        if (bgmClip != null) {
            applyGain(bgmClip, gainDb);
        }
    }

    public static synchronized void stopBgm() {
        if (bgmClip != null) {
            bgmClip.stop();
            bgmClip.close();
            bgmClip = null;
        }
        if (bgmStream != null) {
            closeQuietly(bgmStream);
            bgmStream = null;
        }
    }

    public static synchronized void setMuted(boolean mute) {
        muted = mute;
        if (bgmClip == null) return;
        if (muted) {
            bgmClip.stop();
        } else {
            bgmClip.loop(Clip.LOOP_CONTINUOUSLY);
            bgmClip.start();
        }
    }

    public static boolean isMuted() {
        return muted;
    }

    private static AudioInputStream toPcmSigned(AudioInputStream source) {
        AudioFormat baseFormat = source.getFormat();
        if (baseFormat.getEncoding() == AudioFormat.Encoding.PCM_SIGNED) {
            return source;
        }
        AudioFormat targetFormat = new AudioFormat(
                AudioFormat.Encoding.PCM_SIGNED,
                baseFormat.getSampleRate(),
                16,
                baseFormat.getChannels(),
                baseFormat.getChannels() * 2,
                baseFormat.getSampleRate(),
                false
        );
        return AudioSystem.getAudioInputStream(targetFormat, source);
    }

    private static void applyGain(Clip clip, float gainDb) {
        if (clip.isControlSupported(FloatControl.Type.MASTER_GAIN)) {
            FloatControl gain = (FloatControl) clip.getControl(FloatControl.Type.MASTER_GAIN);
            float clamped = Math.max(gain.getMinimum(), Math.min(gain.getMaximum(), gainDb));
            gain.setValue(clamped);
        }
    }

    /** 리소스 또는 파일에서 wav 바이트를 읽는다. */
    private static byte[] loadBytes(String fileName) {
        String resourcePath = "/" + SOUND_DIR + fileName;
        String[] candidates = {
                SOUND_DIR + fileName,
                "src/main/resources/" + SOUND_DIR + fileName,
                "resources/" + SOUND_DIR + fileName
        };
        try {
            URL url = SoundManager.class.getResource(resourcePath);
            if (url != null) {
                try (InputStream in = url.openStream()) {
                    return in.readAllBytes();
                }
            }
            for (String p : candidates) {
                File f = new File(p);
                if (f.isFile()) {
                    return Files.readAllBytes(f.toPath());
                }
            }
        } catch (IOException e) {
            System.out.println("[SoundManager] 사운드 로딩 오류: " + resourcePath + " - " + e.getMessage());
            return null;
        }
        System.out.println("[SoundManager] 사운드 파일을 찾지 못함: " + resourcePath
                + " (실행 폴더: " + new File("").getAbsolutePath() + ")");
        return null;
    }

    /** BGM: 스트림으로 연다. */
    private static AudioInputStream openAudioStream(String fileName) {
        String resourcePath = "/" + SOUND_DIR + fileName;
        String[] candidates = {
                SOUND_DIR + fileName,
                "src/main/resources/" + SOUND_DIR + fileName,
                "resources/" + SOUND_DIR + fileName
        };
        try {
            URL url = SoundManager.class.getResource(resourcePath);
            if (url != null) {
                return AudioSystem.getAudioInputStream(new BufferedInputStream(url.openStream()));
            }
            for (String p : candidates) {
                File f = new File(p);
                if (f.isFile()) {
                    return AudioSystem.getAudioInputStream(f);
                }
            }
        } catch (UnsupportedAudioFileException | IOException e) {
            System.out.println("[SoundManager] 사운드 로딩 오류: " + resourcePath + " - " + e.getMessage());
            return null;
        }
        System.out.println("[SoundManager] 사운드 파일을 찾지 못함: " + resourcePath
                + " (실행 폴더: " + new File("").getAbsolutePath() + ")");
        return null;
    }

    private static void closeQuietly(AudioInputStream stream) {
        try {
            stream.close();
        } catch (IOException ignored) {
        }
    }
}