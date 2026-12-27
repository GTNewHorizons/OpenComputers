package li.cil.oc.server.machine;

import cpw.mods.fml.common.FMLCommonHandler;
import java.lang.annotation.Annotation;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import li.cil.oc.api.machine.Callback;
import net.minecraft.util.StatCollector;

// A callback annotation whose description can be translated. The signature in front of it is kept as written.
@SuppressWarnings("ClassExplicitlyAnnotation")
public class LocalizedAnnotation implements Callback {
    private static final Pattern SIGNATURE = Pattern.compile("^function\\(.*?\\).*?(?:\\s--? |; )", Pattern.DOTALL);

    private final Callback callback;
    private final String key;

    public LocalizedAnnotation(final Callback callback, final String key) {
        this.callback = callback;
        this.key = key;
    }

    @Override
    public String doc() {
        final String doc = callback.doc();
        // In English the annotation is used, so that the language file cannot override it with outdated text.
        if (doc.isEmpty() || "en_US".equals(FMLCommonHandler.instance().getCurrentLanguage())
                || !StatCollector.canTranslate(key)) {
            return doc;
        }
        final Matcher matcher = SIGNATURE.matcher(doc);
        final String signature = matcher.find() ? matcher.group() : "";
        return signature + StatCollector.translateToLocal(key).replace("[nl]", "\n");
    }

    @Override
    public String value() {
        return callback.value();
    }

    @Override
    public boolean direct() {
        return callback.direct();
    }

    @Override
    public int limit() {
        return callback.limit();
    }

    @Override
    public boolean getter() {
        return callback.getter();
    }

    @Override
    public boolean setter() {
        return callback.setter();
    }

    @Override
    public Class<? extends Annotation> annotationType() {
        return Callback.class;
    }
}
