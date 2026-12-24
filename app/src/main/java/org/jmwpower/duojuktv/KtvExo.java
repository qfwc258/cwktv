package org.jmwpower.duojuktv;

import android.content.Context;
import android.content.ContextWrapper;
import android.net.Uri;
import android.view.Surface;
import java.io.File;
import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 通过宿主 classloader 使用 ExoPlayer（Media3/Exo2），用于补齐 IJK 没有的音频解码器（例如 MP2）。 */
final class KtvExo {
    interface Callback {
        void onPrepared();
        void onCompletion();
        void onError(int what, int extra);
        void onVideoSizeChanged(int width, int height);
    }

    private final Context ctx;
    private final int kind;
    private final ClassLoader[] loaders;
    private final Map<String, Class<?>> classCache = new HashMap<>();
    private Object player;
    private Object selector;
    private String source = "";
    private boolean preparedFired;
    private int videoWidth;
    private int videoHeight;
    private int tone;
    private float volume = 1f;
    Callback callback;

    static KtvExo open(Context context) {
        if (context == null) return null;
        for (int i = 1; i <= 2; i++) {
            try {
                KtvExo e = new KtvExo(context, i);
                KtvLog.d("exo open kind=" + i + " loaders=" + e.loaders.length
                    + " builder=" + (e.cls("builder") != null)
                    + " alt=" + (e.cls("builderAlt") != null)
                    + " rf=" + (e.cls("rfImpl") != null)
                    + " media3ff=" + (e.cls("androidx.media3.decoder.ffmpeg.FfmpegAudioRenderer") != null)
                    + " exo2ff=" + (e.cls("com.google.android.exoplayer2.ext.ffmpeg.FfmpegAudioRenderer") != null));
                if (e.cls("builder") == null && e.cls("builderAlt") == null) continue;
                e.build();
                if (e.player != null) return e;
            } catch (Throwable t) {
                KtvLog.d("exo open fail kind=" + i + " " + t);
            }
        }
        return null;
    }

    private KtvExo(Context context, int kind) {
        this.ctx = context;
        this.kind = kind;
        this.loaders = buildLoaders(context);
    }

    private static ClassLoader[] buildLoaders(Context context) {
        Set<ClassLoader> set = new LinkedHashSet<>();
        try {
            Context c = context;
            for (int i = 0; i < 12 && c != null; i++) {
                try { if (c.getClassLoader() != null) set.add(c.getClassLoader()); } catch (Throwable ignored) {}
                if (c instanceof ContextWrapper) c = ((ContextWrapper) c).getBaseContext();
                else break;
            }
        } catch (Throwable ignored) {}
        try {
            Context app = context.getApplicationContext();
            if (app != null && app.getClassLoader() != null) set.add(app.getClassLoader());
        } catch (Throwable ignored) {}
        try { set.add(KtvExo.class.getClassLoader()); } catch (Throwable ignored) {}
        try { if (Thread.currentThread().getContextClassLoader() != null) set.add(Thread.currentThread().getContextClassLoader()); } catch (Throwable ignored) {}
        try { if (ClassLoader.getSystemClassLoader() != null) set.add(ClassLoader.getSystemClassLoader()); } catch (Throwable ignored) {}
        return set.toArray(new ClassLoader[0]);
    }

    private String className(String role) {
        boolean m3 = kind == 1;
        switch (role) {
            case "builder":
                return m3 ? "androidx.media3.exoplayer.ExoPlayer$Builder"
                    : "com.google.android.exoplayer2.ExoPlayer$Builder";
            case "builderAlt":
                return m3 ? "androidx.media3.exoplayer.ExoPlayer$Builder"
                    : "com.google.android.exoplayer2.SimpleExoPlayer$Builder";
            case "rfImpl":
                return m3 ? "androidx.media3.exoplayer.DefaultRenderersFactory"
                    : "com.google.android.exoplayer2.DefaultRenderersFactory";
            case "rf":
                return m3 ? "androidx.media3.exoplayer.RenderersFactory"
                    : "com.google.android.exoplayer2.RenderersFactory";
            case "selImpl":
                return m3 ? "androidx.media3.exoplayer.trackselection.DefaultTrackSelector"
                    : "com.google.android.exoplayer2.trackselection.DefaultTrackSelector";
            case "mediaItem":
                return m3 ? "androidx.media3.common.MediaItem"
                    : "com.google.android.exoplayer2.MediaItem";
            case "httpFactory":
                return m3 ? "androidx.media3.datasource.DefaultHttpDataSource$Factory"
                    : "com.google.android.exoplayer2.upstream.DefaultHttpDataSource$Factory";
            case "dsFactory":
                return m3 ? "androidx.media3.datasource.DataSource$Factory"
                    : "com.google.android.exoplayer2.upstream.DataSource$Factory";
            case "progFactory":
                return m3 ? "androidx.media3.exoplayer.source.ProgressiveMediaSource$Factory"
                    : "com.google.android.exoplayer2.source.ProgressiveMediaSource$Factory";
            case "trackGroup":
                return m3 ? "androidx.media3.common.TrackGroup"
                    : "com.google.android.exoplayer2.source.TrackGroup";
            case "override":
                return m3 ? "androidx.media3.common.TrackSelectionOverride"
                    : "com.google.android.exoplayer2.trackselection.TrackSelectionOverride";
            case "audioAttrs":
                return m3 ? "androidx.media3.common.AudioAttributes$Builder"
                    : "com.google.android.exoplayer2.audio.AudioAttributes$Builder";
            case "playbackParameters":
                return m3 ? "androidx.media3.common.PlaybackParameters"
                    : "com.google.android.exoplayer2.PlaybackParameters";
            case "loadControlBuilder":
                return m3 ? "androidx.media3.exoplayer.DefaultLoadControl$Builder"
                    : "com.google.android.exoplayer2.DefaultLoadControl$Builder";
            default:
                return role;
        }
    }

    private Class<?> cls(String role) {
        String fqcn = className(role);
        if (classCache.containsKey(fqcn)) return classCache.get(fqcn);
        Class<?> found = null;
        for (ClassLoader loader : loaders) {
            if (loader == null) continue;
            try {
                found = Class.forName(fqcn, false, loader);
                break;
            } catch (Throwable ignored) {
            }
        }
        if (found == null) {
            try {
                found = Class.forName(fqcn);
            } catch (Throwable ignored) {
            }
        }
        classCache.put(fqcn, found);
        return found;
    }

    private static boolean compatible(Class<?> type, Object arg) {
        if (arg == null) return !type.isPrimitive();
        Class<?> c = arg.getClass();
        if (!type.isPrimitive()) return type.isAssignableFrom(c);
        if (type == boolean.class) return c == Boolean.class;
        if (type == int.class) return c == Integer.class;
        if (type == long.class) return c == Long.class;
        if (type == float.class) return c == Float.class;
        if (type == double.class) return c == Double.class;
        if (type == short.class) return c == Short.class || c == Integer.class;
        if (type == byte.class) return c == Byte.class;
        if (type == char.class) return c == Character.class;
        return false;
    }

    private static Object call(Object target, String name, Object... args) throws Exception {
        if (target == null) throw new NoSuchMethodException(name + " on null");
        outer:
        for (Method m : target.getClass().getMethods()) {
            if (!m.getName().equals(name)) continue;
            Class<?>[] types = m.getParameterTypes();
            if (types.length != args.length) continue;
            for (int i = 0; i < types.length; i++) {
                if (!compatible(types[i], args[i])) continue outer;
            }
            return m.invoke(target, args);
        }
        throw new NoSuchMethodException(target.getClass().getName() + "#" + name);
    }

    private static void tryCall(Object target, String name, Object... args) {
        try {
            call(target, name, args);
        } catch (Throwable ignored) {
        }
    }

    private void build() throws Exception {
        Context appCtx = ctx;
        try {
            Context app = ctx.getApplicationContext();
            if (app != null) appCtx = app;
        } catch (Throwable ignored) {}
        Class<?> builderCls = cls("builder");
        if (builderCls == null) builderCls = cls("builderAlt");
        if (builderCls == null) throw new ClassNotFoundException("ExoPlayer.Builder");

        Object renderers = null;
        Class<?> renderersCls = cls("rfImpl");
        if (renderersCls != null) {
            try {
                renderers = renderersCls.getConstructor(Context.class).newInstance(appCtx);
            } catch (Throwable ignored) {
            }
        }
        boolean extMode = false;
        if (renderers != null) {
            try {
                call(renderers, "setExtensionRendererMode", 2);
                extMode = true;
            } catch (Throwable t) {
                KtvLog.d("exo extension mode fail " + t);
            }
            tryCall(renderers, "setEnableDecoderFallback", true);
        }
        KtvLog.d("exo build kind=" + kind + " renderers=" + (renderers != null)
            + " extMode=" + extMode);

        Class<?> selectorCls = cls("selImpl");
        KtvLog.d("exo selector class=" + (selectorCls != null));
        if (selectorCls != null) {
            try {
                selector = selectorCls.getConstructor(Context.class).newInstance(appCtx);
            } catch (Throwable ignored) {
                try {
                    selector = selectorCls.newInstance();
                } catch (Throwable ignored2) {
                }
            }
        }

        Object builder = null;
        Class<?> renderersIface = cls("rf");
        if (renderers != null && renderersIface != null) {
            try {
                builder = builderCls.getConstructor(Context.class, renderersIface).newInstance(appCtx, renderers);
            } catch (Throwable ignored) {
            }
        }
        if (builder == null) {
            try {
                builder = builderCls.getConstructor(Context.class).newInstance(appCtx);
            } catch (Throwable ignored) {
                try {
                    builder = builderCls.newInstance();
                } catch (Throwable ignored2) {
                }
            }
        }
        if (builder == null) throw new Exception("ExoPlayer.Builder create fail");
        if (selector != null) tryCall(builder, "setTrackSelector", selector);
        if (renderers != null) tryCall(builder, "setRenderersFactory", renderers);

        Class<?> lcCls = cls("loadControlBuilder");
        if (lcCls != null) {
            try {
                Object lc = lcCls.newInstance();
                tryCall(lc, "setBufferDurationsMs", 20000, 40000, 1500, 2000);
                tryCall(lc, "setPrioritizeTimeOverSizeThresholds", true);
                Object built = call(lc, "build");
                tryCall(builder, "setLoadControl", built);
            } catch (Throwable ignored) {
            }
        }

        player = call(builder, "build");
        if (player == null) throw new Exception("ExoPlayer build null");
        KtvLog.d("exo built kind=" + kind + " class=" + player.getClass().getName());

        try {
            Class<?> attrsCls = cls("audioAttrs");
            Object attrsBuilder = attrsCls.newInstance();
            tryCall(attrsBuilder, "setUsage", 1);
            tryCall(attrsBuilder, "setContentType", 2);
            Object attrs = call(attrsBuilder, "build");
            try {
                call(player, "setAudioAttributes", attrs, true);
            } catch (Throwable ignored) {
                tryCall(player, "setAudioAttributes", attrs);
            }
        } catch (Throwable ignored) {
        }
        tryCall(player, "setHandleAudioBecomingNoisy", true);
        tryCall(player, "setWakeMode", 2);
        tryCall(player, "setVolume", volume);
        if (tone != 0) setTone(tone);
        addListener();
    }

    private void addListener() throws Exception {
        Class<?> listenerType = null;
        for (Method m : player.getClass().getMethods()) {
            if (!m.getName().equals("addListener") || m.getParameterCount() != 1) continue;
            Class<?> type = m.getParameterTypes()[0];
            if (type.isInterface()) {
                listenerType = type;
                break;
            }
        }
        if (listenerType == null) return;
        final Class<?> type = listenerType;
        InvocationHandler handler = (proxy, method, args) -> {
            String name = method.getName();
            if (name.equals("hashCode")) return System.identityHashCode(proxy);
            if (name.equals("equals")) return args != null && args.length > 0 && proxy == args[0];
            if (name.equals("toString")) return "KtvExo";
            try {
                if (name.equals("onPlaybackStateChanged")) {
                    int state = args != null && args.length > 0 && args[0] instanceof Integer ? (Integer) args[0] : 1;
                    handleState(state);
                } else if (name.equals("onPlayerStateChanged")) {
                    int state = args != null && args.length > 1 && args[1] instanceof Integer ? (Integer) args[1] : 1;
                    handleState(state);
                } else if (name.equals("onPlayerError")) {
                    KtvLog.d("exo player error " + (args != null && args.length > 0 ? args[0] : ""));
                    if (callback != null) callback.onError(1, 0);
                } else if (name.equals("onVideoSizeChanged") && args != null && args.length > 0) {
                    int w = 0, h = 0;
                    if (args[0] instanceof Integer && args.length > 1 && args[1] instanceof Integer) {
                        w = (Integer) args[0];
                        h = (Integer) args[1];
                    } else if (args[0] != null) {
                        try {
                            Object v = call(args[0], "getWidth");
                            if (v instanceof Integer) w = (Integer) v;
                        } catch (Throwable ignored) {
                            try {
                                Object v = args[0].getClass().getField("width").get(args[0]);
                                if (v instanceof Integer) w = (Integer) v;
                            } catch (Throwable ignored2) {}
                        }
                        try {
                            Object v = call(args[0], "getHeight");
                            if (v instanceof Integer) h = (Integer) v;
                        } catch (Throwable ignored) {
                            try {
                                Object v = args[0].getClass().getField("height").get(args[0]);
                                if (v instanceof Integer) h = (Integer) v;
                            } catch (Throwable ignored2) {}
                        }
                    }
                    if (w > 0 && h > 0) {
                        videoWidth = w;
                        videoHeight = h;
                        if (callback != null) callback.onVideoSizeChanged(w, h);
                    }
                }
            } catch (Throwable ignored) {
            }
            return defaultValue(method.getReturnType());
        };
        Object proxy = Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler);
        call(player, "addListener", proxy);
    }

    private void handleState(int state) {
        // ExoPlayer: 1=IDLE, 2=BUFFERING, 3=READY, 4=ENDED
        if (state == 3) {
            if (!preparedFired) {
                preparedFired = true;
                KtvLog.d("exo ready kind=" + kind);
                if (callback != null) callback.onPrepared();
            }
        } else if (state == 4) {
            KtvLog.d("exo ended kind=" + kind);
            if (callback != null) callback.onCompletion();
        }
    }

    private static Object defaultValue(Class<?> type) {
        if (type == void.class) return null;
        if (type == boolean.class) return Boolean.FALSE;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == short.class) return (short) 0;
        if (type == byte.class) return (byte) 0;
        if (type == float.class) return 0f;
        if (type == double.class) return 0d;
        if (type == char.class) return '\0';
        return null;
    }

    void configure(Context context) {
        if (player == null) return;
        try {
            Class<?> attrsCls = cls("audioAttrs");
            Object attrsBuilder = attrsCls.newInstance();
            tryCall(attrsBuilder, "setUsage", 1);
            tryCall(attrsBuilder, "setContentType", 2);
            Object attrs = call(attrsBuilder, "build");
            try {
                call(player, "setAudioAttributes", attrs, true);
            } catch (Throwable ignored) {
                tryCall(player, "setAudioAttributes", attrs);
            }
        } catch (Throwable ignored) {
        }
    }

    void reset() {
        releasePlayer();
        preparedFired = false;
        source = "";
        try {
            build();
        } catch (Throwable ignored) {
            player = null;
        }
    }

    void release() {
        releasePlayer();
    }

    private void releasePlayer() {
        if (player != null) {
            tryCall(player, "release");
            player = null;
        }
        selector = null;
    }

    boolean isReady() {
        return player != null;
    }

    void setSurface(Surface surface) {
        if (player == null) return;
        try {
            call(player, "setVideoSurface", surface);
        } catch (Throwable ignored) {
            tryCall(player, "setSurface", surface);
        }
    }

    void setDataSource(String url) {
        source = url == null ? "" : url;
    }

    void prepareAsync() throws Exception {
        if (player == null) throw new IllegalStateException("ExoPlayer 未创建");
        preparedFired = false;
        Uri uri;
        if (source.startsWith("http://") || source.startsWith("https://") || source.startsWith("file://")) {
            uri = Uri.parse(source);
        } else {
            uri = Uri.fromFile(new File(source));
        }
        Class<?> itemCls = cls("mediaItem");
        Object item = null;
        if (itemCls != null) {
            try {
                item = itemCls.getMethod("fromUri", Uri.class).invoke(null, uri);
            } catch (Throwable ignored) {
            }
            if (item == null) {
                // 某些旧版本没有 fromUri
                try {
                    Class<?> b = null;
                    for (Class<?> c : itemCls.getDeclaredClasses()) {
                        if (c.getSimpleName().equals("Builder")) {
                            b = c;
                            break;
                        }
                    }
                    if (b != null) {
                        Object ib = b.newInstance();
                        tryCall(ib, "setUri", uri);
                        item = call(ib, "build");
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        Object mediaSource = null;
        if (item != null && source.startsWith("http")) {
            try {
                Class<?> httpCls = cls("httpFactory");
                Class<?> dsCls = cls("dsFactory");
                Class<?> progCls = cls("progFactory");
                if (httpCls != null && dsCls != null && progCls != null) {
                    Object http = httpCls.newInstance();
                    tryCall(http, "setUserAgent", "okhttp/3.8.0");
                    tryCall(http, "setAllowCrossProtocolRedirects", true);
                    tryCall(http, "setConnectTimeoutMs", 15000);
                    tryCall(http, "setReadTimeoutMs", 20000);
                    Object prog = progCls.getConstructor(dsCls).newInstance(http);
                    mediaSource = call(prog, "createMediaSource", item);
                }
            } catch (Throwable ignored) {
            }
        }
        Object media = mediaSource != null ? mediaSource : item;
        if (media == null) throw new IllegalStateException("ExoPlayer 没有 MediaItem");
        try {
            call(player, "setMediaSource", media);
        } catch (Throwable ignored) {
            tryCall(player, "setMediaItem", media);
        }
        KtvLog.d("exo prepare kind=" + kind + " mediaSource=" + (mediaSource != null));
        tryCall(player, "setPlayWhenReady", false);
        call(player, "prepare");
    }

    void start() {
        tryCall(player, "setPlayWhenReady", true);
    }

    void pause() {
        tryCall(player, "setPlayWhenReady", false);
    }

    void seekTo(long ms) {
        try {
            call(player, "seekTo", Math.max(0L, ms));
        } catch (Throwable ignored) {
        }
    }

    boolean isPlaying() {
        try {
            Object v = call(player, "isPlaying");
            return v instanceof Boolean && (Boolean) v;
        } catch (Throwable ignored) {
            return false;
        }
    }

    long getCurrentPosition() {
        try {
            Object v = call(player, "getCurrentPosition");
            return v instanceof Long ? Math.max(0L, (Long) v) : 0L;
        } catch (Throwable ignored) {
            return 0L;
        }
    }

    long getDuration() {
        try {
            Object v = call(player, "getDuration");
            if (v instanceof Long) {
                long d = (Long) v;
                return d > 0 ? d : 0L;
            }
        } catch (Throwable ignored) {
        }
        return 0L;
    }

    int getVideoWidth() {
        return videoWidth;
    }

    int getVideoHeight() {
        return videoHeight;
    }

    void setVolume(float left, float right) {
        volume = (left + right) / 2f;
        tryCall(player, "setVolume", volume);
    }

    int getAudioSessionId() {
        try {
            Object v = call(player, "getAudioSessionId");
            return v instanceof Integer ? (Integer) v : 0;
        } catch (Throwable ignored) {
            return 0;
        }
    }

    void setTone(int step) {
        tone = step;
        if (player == null) return;
        try {
            float pitch = (float) Math.pow(2.0, step / 12.0);
            Class<?> ppCls = cls("playbackParameters");
            if (ppCls == null) return;
            Object pp = null;
            try {
                pp = ppCls.getConstructor(float.class, float.class).newInstance(1f, pitch);
            } catch (Throwable ignored) {
                try {
                    pp = ppCls.getConstructor(float.class).newInstance(1f);
                } catch (Throwable ignored2) {
                }
            }
            if (pp != null) {
                try {
                    call(player, "setPlaybackParameters", pp);
                } catch (Throwable ignored) {
                    tryCall(player, "setPlaybackSpeed", 1f);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** 音轨组里的音轨数：media3 有 getLength()，Exo2 是 public int length 字段，两种都兼容。 */
    private static int groupLength(Object g) {
        if (g == null) return 0;
        try {
            Object v = call(g, "getLength");
            if (v instanceof Integer) return (Integer) v;
        } catch (Throwable ignored) {}
        try {
            java.lang.reflect.Field f = g.getClass().getField("length");
            Object v = f.get(g);
            if (v instanceof Integer) return (Integer) v;
        } catch (Throwable ignored) {}
        return 0;
    }

    int audioTrackCount() {
        List<Object> groups = audioGroups();
        int count = 0;
        for (Object g : groups) count += Math.max(0, groupLength(g));
        return count;
    }

    private List<Object> audioGroups() {
        List<Object> out = new ArrayList<>();
        if (player == null) return out;
        try {
            Object tracks = call(player, "getCurrentTracks");
            Object groups = call(tracks, "getGroups");
            if (groups instanceof List) {
                for (Object g : (List<?>) groups) {
                    try {
                        Object type = call(g, "getType");
                        if (type instanceof Integer && (Integer) type == 1) out.add(g);
                    } catch (Throwable ignored) {
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    boolean selectAudioTrack(boolean original) {
        if (player == null) return false;
        List<Object> groups = audioGroups();
        List<Object> indices = new ArrayList<>();
        List<Boolean> selected = new ArrayList<>();
        for (Object g : groups) {
            int len = Math.max(0, groupLength(g));
            for (int i = 0; i < len; i++) {
                boolean sel = false;
                try {
                    Object v = call(g, "isTrackSelected", i);
                    sel = v instanceof Boolean && (Boolean) v;
                } catch (Throwable ignored) {
                }
                indices.add(g);
                selected.add(sel);
            }
        }
        int count = indices.size();
        if (count == 0) return false;
        int pick = (original || count < 2) ? 0 : 1;
        if (selected.get(pick)) return true;
        try {
            Object group = indices.get(pick);
            Object trackGroup;
            try {
                trackGroup = call(group, "getMediaTrackGroup");
            } catch (Throwable ignored) {
                trackGroup = call(group, "getTrackGroup");
            }
            int trackIndex = 0;
            for (int i = 0; i < pick; i++) {
                if (indices.get(i) == group) trackIndex++;
            }
            Object override = newOverride(trackGroup, trackIndex);
            Object params = null;
            try {
                params = call(player, "getTrackSelectionParameters");
            } catch (Throwable ignored) {
            }
            if (params != null) {
                Object builder = call(params, "buildUpon");
                tryCall(builder, "setOverrideForType", override);
                call(player, "setTrackSelectionParameters", call(builder, "build"));
                return true;
            }
            if (selector != null) {
                Object p = call(selector, "getParameters");
                Object builder = call(p, "buildUpon");
                tryCall(builder, "setOverrideForType", override);
                call(selector, "setParameters", call(builder, "build"));
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    private Object newOverride(Object trackGroup, int trackIndex) throws Exception {
        Class<?> overrideCls = cls("override");
        if (overrideCls == null) throw new ClassNotFoundException("TrackSelectionOverride");
        for (Constructor<?> ctor : overrideCls.getConstructors()) {
            Class<?>[] types = ctor.getParameterTypes();
            if (types.length != 2) continue;
            if (!types[0].isAssignableFrom(trackGroup.getClass())) continue;
            if (types[1] == int.class) {
                return ctor.newInstance(trackGroup, trackIndex);
            }
            if (types[1] == int[].class) {
                return ctor.newInstance(trackGroup, new int[]{trackIndex});
            }
            if (types[1].isAssignableFrom(List.class)) {
                return ctor.newInstance(trackGroup, Collections.singletonList(trackIndex));
            }
        }
        throw new NoSuchMethodException("TrackSelectionOverride(TrackGroup, int/List)");
    }
}
