package local.plaincraft.twilightteleportintent;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Signals the client to suspend old-position VSS/Voxy work before a teleport cinematic exists. */
public record TeleportPrewarmStatePayload(boolean preparing) implements CustomPacketPayload {
    public static final Type<TeleportPrewarmStatePayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(
                    TwilightTeleportIntentFilter.MOD_ID,
                    "prewarm_state"
            )
    );
    public static final StreamCodec<RegistryFriendlyByteBuf, TeleportPrewarmStatePayload> CODEC =
            CustomPacketPayload.codec(TeleportPrewarmStatePayload::write, TeleportPrewarmStatePayload::new);

    private TeleportPrewarmStatePayload(RegistryFriendlyByteBuf buffer) {
        this(buffer.readBoolean());
    }

    private void write(RegistryFriendlyByteBuf buffer) {
        buffer.writeBoolean(preparing);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
