package li.cil.oc.integration.gregtech;

import gregtech.api.interfaces.tileentity.IGregTechDeviceInformation;
import java.util.List;
import net.minecraft.util.IChatComponent;

/**
 * Calls GT's static interface methods for the Scala code. Scala 2.11 compiles a call to a static interface method
 * as a plain Methodref, which the JVM rejects with an IncompatibleClassChangeError.
 */
public final class DeviceInformation {
    private DeviceInformation() {}

    /** The lines as plain text, translated on the server. Safe on a dedicated server. */
    public static String[] toPlainText(final List<IChatComponent> lines) {
        return IGregTechDeviceInformation.toPlainText(lines).toArray(new String[0]);
    }
}
