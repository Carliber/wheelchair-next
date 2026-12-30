package carliber.network;

import cpw.mods.fml.common.network.simpleimpl.IMessage;
import cpw.mods.fml.common.network.simpleimpl.IMessageHandler;
import cpw.mods.fml.common.network.simpleimpl.MessageContext;
import io.netty.buffer.ByteBuf;

/**
 * Server -> client: push the live staff profile when the staff page opens (so
 * the GUI starts from the truth, not the static defaults). Written into
 * StaffProfile's client mirror by the ClientTaskQueue.
 */
public class PacketStaffCfgSync implements IMessage {
    public boolean silk;
    public int fortune;
    public int topMode;
    public int range;
    public int shape;
    public int mode;
    public int time;

    public PacketStaffCfgSync() {}

    public PacketStaffCfgSync(carliber.value.StaffProfile p) {
        silk = p.silk;
        fortune = p.fortune;
        topMode = p.topMode;
        range = p.range;
        shape = p.shape;
        mode = p.mode;
        time = p.time;
    }

    @Override
    public void fromBytes(ByteBuf buf) {
        silk = buf.readByte() != 0;
        fortune = buf.readByte() & 0xFF;
        topMode = buf.readByte();
        range = buf.readByte();
        shape = buf.readByte();
        mode = buf.readByte();
        time = buf.readInt();
    }

    @Override
    public void toBytes(ByteBuf buf) {
        buf.writeByte(silk ? 1 : 0);
        buf.writeByte(fortune);
        buf.writeByte(topMode);
        buf.writeByte(range);
        buf.writeByte(shape);
        buf.writeByte(mode);
        buf.writeInt(time);
    }

    public static class Handler implements IMessageHandler<PacketStaffCfgSync, IMessage> {
        @Override
        public IMessage onMessage(final PacketStaffCfgSync msg, final MessageContext ctx) {
            carliber.client.ClientTaskQueue.add(new Runnable() {
                public void run() {
                    carliber.value.StaffProfile.cSilk = msg.silk;
                    carliber.value.StaffProfile.cFortune = msg.fortune;
                    carliber.value.StaffProfile.cTopMode = msg.topMode;
                    carliber.value.StaffProfile.cRange = msg.range;
                    carliber.value.StaffProfile.cShape = msg.shape;
                    carliber.value.StaffProfile.cMode = msg.mode;
                    carliber.value.StaffProfile.cTime = msg.time;
                    carliber.value.StaffProfile.cVersion++; 
                }
            });
            return null;
        }
    }
}
