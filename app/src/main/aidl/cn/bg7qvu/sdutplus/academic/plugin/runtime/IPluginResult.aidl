package cn.bg7qvu.sdutplus.academic.plugin.runtime;
import android.os.ParcelFileDescriptor;
oneway interface IPluginResult {
    void complete(String operationId, in ParcelFileDescriptor result);
}
