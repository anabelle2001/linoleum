package io.github.anabelle2001.linoleum.core;

import java.security.GeneralSecurityException;
import java.util.Arrays;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * The cryptographic building blocks of Tile's TOA protocol. See docs/protocol.md.
 *
 * <p>Every MAC in the protocol is {@code HMAC-SHA256(key, input)} where the input
 * is the concatenation of the parts, <b>zero-padded or truncated to exactly 32
 * bytes</b>.
 */
public final class TileCrypto {
    private TileCrypto() {}

    public static final int AUTH_KEY_LENGTH = 16;
    public static final int MIC_LENGTH = 4;
    static final int APP_TO_TILE = 1;
    static final int TILE_TO_APP = 0;

    /** HMAC-SHA256 over the parts, padded/truncated to 32 bytes. */
    public static byte[] h(byte[] key, Object... parts) {
        byte[] input = Arrays.copyOf(Bytes.concat(parts), 32);
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(input);
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HmacSHA256 unavailable", e);
        }
    }

    /** Session (channel) key: {@code H(authKey, randA || randT || cid || token)[0:16]}. */
    public static byte[] sessionKey(byte[] authKey, byte[] randA, byte[] channelRand, int cid, byte[] token) {
        return Arrays.copyOf(h(authKey, randA, channelRand, cid, token), 16);
    }

    /**
     * Message integrity code for a channel frame. {@code msg} is TOA_CMD/RSP byte plus payload.
     *
     * @param direction {@link #APP_TO_TILE} or {@link #TILE_TO_APP}
     */
    public static byte[] mic(byte[] sessionKey, long nonce, int direction, byte[] msg) {
        return Arrays.copyOf(h(sessionKey, Bytes.le64(nonce), direction, msg.length, msg), MIC_LENGTH);
    }

    /**
     * Expected {@code SRES_T} in the AUTHENTICATE response, per Tile's {@code toa.h}:
     * {@code H(authKey, pad16(randA) || pad16(randT))[4:8]}. Lets us tell early
     * whether we hold the right key. Unverified on real hardware: callers must
     * treat a mismatch as a hint, not a failure.
     */
    public static byte[] expectedSres(byte[] authKey, byte[] randA, byte[] randT) {
        byte[] h = h(authKey, Arrays.copyOf(randA, 16), Arrays.copyOf(randT, 16));
        return Arrays.copyOfRange(h, 4, 8);
    }
}
