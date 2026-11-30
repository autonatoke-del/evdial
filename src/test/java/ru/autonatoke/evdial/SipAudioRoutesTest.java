package ru.autonatoke.evdial;

import java.lang.reflect.Proxy;
import org.junit.Test;
import org.linphone.core.AudioDevice;
import org.linphone.core.Call;
import org.linphone.core.Core;
import static org.junit.Assert.*;

public class SipAudioRoutesTest {
    interface Callback { Object get(String method,Object[] args); }
    private static <T> T mock(Class<T> type,Callback callback) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(),new Class<?>[]{type},
                (obj,method,args)->callback.get(method.getName(),args)));
    }
    private static AudioDevice device(String id,String name,AudioDevice.Type type,boolean play,boolean record) {
        return mock(AudioDevice.class,(method,args)->{
            switch(method) {
                case "getId": return id;
                case "getDeviceName": return name;
                case "getDriverName": return "test-audio";
                case "getType": return type;
                case "hasCapability":
                    return (args[0]==AudioDevice.Capabilities.CapabilityPlay && play)
                            || (args[0]==AudioDevice.Capabilities.CapabilityRecord && record);
                default: throw new AssertionError(method);
            }
        });
    }
    static final class Scenario {
        final AudioDevice mic=device("mic","Phone mic",AudioDevice.Type.Microphone,false,true);
        final AudioDevice ear=device("ear","Phone",AudioDevice.Type.Earpiece,true,false);
        final AudioDevice speaker=device("speaker","Phone speaker",AudioDevice.Type.Speaker,true,false);
        final AudioDevice carOut=device("car-out","Car",AudioDevice.Type.Bluetooth,true,false);
        final AudioDevice carIn=device("car-in","Car",AudioDevice.Type.Bluetooth,false,true);
        final AudioDevice mediaOnly=device("only-media","Other",AudioDevice.Type.Bluetooth,true,false);
        AudioDevice[] devices={mic,ear,speaker,carOut,carIn,mediaOnly};
        AudioDevice output=ear,input=mic;
        final Core core=mock(Core.class,(method,args)->{
            if(method.equals("getExtendedAudioDevices"))return devices;
            throw new AssertionError(method);
        });
        final SipAudioRoutes routes=new SipAudioRoutes(core);
        final Call call=mock(Call.class,(method,args)->{
            switch(method){
                case "getOutputAudioDevice": return output;
                case "getInputAudioDevice": return input;
                case "setOutputAudioDevice": output=(AudioDevice)args[0];return null;
                case "setInputAudioDevice": input=(AudioDevice)args[0];return null;
                case "getState": return Call.State.StreamsRunning;
                default: throw new AssertionError(method);
            }
        });
    }
    @Test public void switchesBothSidesAndExcludesMediaOnly() {
        Scenario a=new Scenario();
        assertEquals(3,a.routes.choices().size());
        assertFalse(a.routes.select(a.call,"only-media"));
        assertTrue(a.routes.select(a.call,"car-out"));
        assertSame(a.carOut,a.output); assertSame(a.carIn,a.input);
        assertTrue(a.routes.select(a.call,"speaker"));
        assertSame(a.speaker,a.output); assertSame(a.mic,a.input);
    }
    @Test public void lostCarReturnsToHandsetAndStaleMenuCannotSelectCar() {
        Scenario a=new Scenario();
        assertTrue(a.routes.select(a.call,"car-out"));
        // Simulate the system reporting speaker before the disconnected-device list.
        a.output=a.speaker;
        a.routes.changed(a.call);
        a.devices=new AudioDevice[]{a.mic,a.ear,a.speaker};
        a.routes.changed(a.call);
        assertSame(a.ear,a.output); assertSame(a.mic,a.input);
        assertFalse(a.routes.select(a.call,"car-out"));
    }
    @Test public void explicitSpeakerIsNotOverriddenWhenCarLaterLeaves() {
        Scenario a=new Scenario();
        assertTrue(a.routes.select(a.call,"car-out"));
        assertTrue(a.routes.select(a.call,"speaker"));
        a.devices=new AudioDevice[]{a.mic,a.ear,a.speaker};
        a.routes.changed(a.call);
        assertSame(a.speaker,a.output); assertSame(a.mic,a.input);
    }
}
