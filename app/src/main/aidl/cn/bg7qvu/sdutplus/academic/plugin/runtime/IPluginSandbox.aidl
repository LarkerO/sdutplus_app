package cn.bg7qvu.sdutplus.academic.plugin.runtime;
import android.os.ParcelFileDescriptor;
import cn.bg7qvu.sdutplus.academic.plugin.runtime.IPluginHost;
import cn.bg7qvu.sdutplus.academic.plugin.runtime.IPluginResult;
interface IPluginSandbox {
    void execute(in ParcelFileDescriptor input, IPluginHost host, IPluginResult callback);
    void cancel(String operationId);
}
