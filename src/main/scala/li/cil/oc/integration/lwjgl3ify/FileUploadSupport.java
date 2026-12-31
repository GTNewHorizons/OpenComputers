package li.cil.oc.integration.lwjgl3ify;

import li.cil.oc.client.gui.traits.InputBuffer;
import li.cil.oc.integration.lwjgl3ify.IFileUpload;
import me.eigenraven.lwjgl3ify.api.Lwjgl3Aware;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import org.lwjgl.sdl.SDLEvents;
import org.lwjgl.sdl.SDLKeyboard;
import org.lwjgl.sdl.SDLKeycode;
import org.lwjgl.sdl.SDLScancode;
import org.lwjgl.sdl.SDL_Event;
import org.lwjgl.sdl.SDL_EventFilter;
import org.lwjgl.system.MemoryUtil;

import java.util.Arrays;

import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_DROP_FILE;
import static org.lwjgl.sdl.SDLEvents.SDL_EVENT_KEY_DOWN;

@Lwjgl3Aware
class FileUploadSupport implements IFileUpload {
    @Lwjgl3Aware
    class DropFileFilter extends SDL_EventFilter {
        @Override
        public boolean invoke(long userdata, long eventPtr) {
            SDL_Event event = SDL_Event.create(eventPtr);
            if (event.type() == SDL_EVENT_DROP_FILE) {
                GuiScreen screen = Minecraft.getMinecraft().currentScreen;
                if (screen instanceof InputBuffer) {
                    String file = MemoryUtil.memUTF8Safe(event.drop().data());
                    if (file != null) ((InputBuffer) screen).handleDropFile(file);
                }
            } else if (event.type() == SDL_EVENT_KEY_DOWN && event.key().scancode() == SDLScancode.SDL_SCANCODE_KP_PERIOD) {
                decimalTimes[decimalCount++ % decimalTimes.length] = event.key().timestamp();
            }
            return true;
        }
    }

    DropFileFilter filter = new DropFileFilter();

    // When the decimal key was pressed last, which is how to find its events among those of the game.
    private final long[] decimalTimes = new long[16];
    private int decimalCount = 0;

    @Override
    public void init() {
        SDLEvents.SDL_AddEventWatch(filter, MemoryUtil.NULL);
    }

    @Override
    public boolean isNumLockOn() {
        // There is no num lock on Macs, the numpad always types numbers.
        return Minecraft.isRunningOnMac || (SDLKeyboard.SDL_GetModState() & SDLKeycode.SDL_KMOD_NUM) != 0;
    }

    @Override
    public boolean isDecimal(long eventTime) {
        return Arrays.stream(decimalTimes).anyMatch(time -> time == eventTime);
    }
}