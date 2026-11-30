package ru.autonatoke.evdial;

import java.util.ArrayList;
import java.util.List;
import org.linphone.core.AudioDevice;
import org.linphone.core.Call;
import org.linphone.core.Core;

/** Select a playback and capture pair, not an output-only Bluetooth media device. */
final class SipAudioRoutes {
    static final class Choice {
        final String id, label;
        final AudioDevice out, in;
        Choice(AudioDevice out, AudioDevice in) {
            this.out=out; this.in=in; this.id=out.getId();
            this.label=bluetooth(out) ? "Bluetooth · "+out.getDeviceName() : label(out);
        }
        boolean matches(Call c) {
            return same(out,c.getOutputAudioDevice()) && same(in,c.getInputAudioDevice());
        }
    }
    private final Core core;
    private Call rememberedCall;
    private String rememberedBluetooth;
    private boolean switching;
    SipAudioRoutes(Core core) { this.core=core; }

    static boolean same(AudioDevice a,AudioDevice b) {
        return a!=null && b!=null && a.getId().equals(b.getId());
    }
    static boolean bluetooth(AudioDevice d) {
        return d!=null && d.getType().name().startsWith("Bluetooth");
    }
    private static boolean handset(AudioDevice d) {
        return d.getType()==AudioDevice.Type.Earpiece || d.getType()==AudioDevice.Type.Speaker;
    }
    static String label(AudioDevice d) {
        if(d==null) return "Системный";
        if(d.getType()==AudioDevice.Type.Earpiece) return "У уха";
        if(d.getType()==AudioDevice.Type.Speaker) return "Громкая связь";
        return bluetooth(d) ? "Bluetooth" : "Системный";
    }
    List<Choice> choices() {
        List<Choice> result=new ArrayList<>();
        AudioDevice[] devices=core.getExtendedAudioDevices();
        if(devices==null)return result;
        for(AudioDevice out:devices){
            if((!handset(out) && !bluetooth(out)) || !out.hasCapability(AudioDevice.Capabilities.CapabilityPlay))continue;
            AudioDevice input=null;
            if(out.hasCapability(AudioDevice.Capabilities.CapabilityRecord)) input=out;
            if(input==null)for(AudioDevice in:devices){
                if(!in.hasCapability(AudioDevice.Capabilities.CapabilityRecord))continue;
                if(bluetooth(out) ? bluetooth(in) && out.getDeviceName().equals(in.getDeviceName())
                        && out.getDriverName().equals(in.getDriverName())
                        : "Microphone".equals(in.getType().name())){
                    input=in;break;
                }
            }
            if(input!=null && result.stream().noneMatch(c->c.id.equals(out.getId())))result.add(new Choice(out,input));
        }
        return result;
    }
    boolean select(Call call,String key){
        for(Choice c:choices()) if(c.id.equals(key)){
            if(!apply(call,c))return false;
            if(!bluetooth(c.out))rememberedBluetooth=null;
            changed(call);return true;
        }
        return false;
    }
    private boolean apply(Call c,Choice route){
        if(switching)return false;
        switching=true;
        try{
            c.setOutputAudioDevice(route.out);
            c.setInputAudioDevice(route.in);
            return true;
        }catch(RuntimeException disconnected){
            return false;
        }finally{switching=false;}
    }
    void changed(Call call){
        if(switching)return;
        if(call!=rememberedCall){rememberedCall=call;rememberedBluetooth=null;}
        if(call==null)return;
        AudioDevice current=call.getOutputAudioDevice();
        List<Choice> choices=choices();
        String previous=rememberedBluetooth;
        if(bluetooth(current)&&choices.stream().anyMatch(c->c.id.equals(current.getId()))){
            rememberedBluetooth=current.getId();
            return;
        }
        if(previous==null)return;
        if(choices.stream().anyMatch(c->c.id.equals(previous))){
            if(current!=null && current.getType()!=AudioDevice.Type.Speaker && !bluetooth(current))rememberedBluetooth=null;
            return;
        }
        rememberedBluetooth=null;
        if(call.getState()!=Call.State.StreamsRunning && call.getState()!=Call.State.Connected)return;
        if(current!=null && !bluetooth(current) && current.getType()!=AudioDevice.Type.Speaker)return;
        for(Choice c:choices)if(c.out.getType()==AudioDevice.Type.Earpiece){apply(call,c);return;}
    }
}
