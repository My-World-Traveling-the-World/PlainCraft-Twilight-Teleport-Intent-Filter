package local.plaincraft.twilightteleportintent;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Client marker sent immediately before Xaero World Map submits its teleport command. */
public record XaeroMapTeleportIntentPayload(int targetX, int targetZ) implements CustomPacketPayload {
    public static final Type<XaeroMapTeleportIntentPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(TwilightTeleportIntentFilter.MOD_ID, "xaero_map_teleport_intent")
    );
    public static final StreamCodec<RegistryFriendlyByteBuf, XaeroMapTeleportIntentPayload> CODEC =
            CustomPacketPayload.codec(XaeroMapTeleportIntentPayload::write, XaeroMapTeleportIntentPayload::new);

    private XaeroMapTeleportIntentPayload(RegistryFriendlyByteBuf buffer) {
        this(buffer.readInt(), buffer.readInt());
    }

    private void write(RegistryFriendlyByteBuf buffer) {
        buffer.writeInt(this.targetX);
        buffer.writeInt(this.targetZ);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
