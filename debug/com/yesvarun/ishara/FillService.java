package com.yesvarun.ishara;

import android.app.assist.AssistStructure;
import android.os.CancellationSignal;
import android.service.autofill.AutofillService;
import android.service.autofill.Dataset;
import android.service.autofill.FillCallback;
import android.service.autofill.FillRequest;
import android.service.autofill.FillResponse;
import android.service.autofill.SaveCallback;
import android.service.autofill.SaveRequest;
import android.util.Log;
import android.util.Pair;
import android.view.autofill.AutofillId;
import android.view.autofill.AutofillValue;
import android.widget.RemoteViews;

/** Stands in for Google or Samsung Pass in the automatic tests: offers one saved login. */
public final class FillService extends AutofillService {
    private AutofillId user, pass;
    private String domain;
    @Override public void onFillRequest(FillRequest r, CancellationSignal c, FillCallback back) {
        user = pass = null; domain = "";
        AssistStructure s = r.getFillContexts().get(r.getFillContexts().size() - 1).getStructure();
        for (int i = 0; i < s.getWindowNodeCount(); i++) visit(s.getWindowNodeAt(i).getRootViewNode());
        Log.i("IsharaTest", "FILL asked domain=" + domain + " user=" + (user != null) + " pass=" + (pass != null));
        if (user == null || pass == null) { back.onSuccess(null); return; }
        RemoteViews v = new RemoteViews(getPackageName(), android.R.layout.simple_list_item_1);
        v.setTextViewText(android.R.id.text1, "Saved login");
        back.onSuccess(new FillResponse.Builder().addDataset(new Dataset.Builder(v).setValue(user, AutofillValue.forText("varun-test")).setValue(pass, AutofillValue.forText("saved-77")).build()).build());
    }
    private void visit(AssistStructure.ViewNode n) {
        if (n.getWebDomain() != null) domain = n.getWebDomain();
        if (n.getHtmlInfo() != null && n.getHtmlInfo().getAttributes() != null && "input".equalsIgnoreCase(n.getHtmlInfo().getTag()))
            for (Pair<String, String> a : n.getHtmlInfo().getAttributes()) if ("type".equals(a.first)) { if ("password".equals(a.second)) pass = n.getAutofillId(); else if ("text".equals(a.second)) user = n.getAutofillId(); }
        for (int i = 0; i < n.getChildCount(); i++) visit(n.getChildAt(i));
    }
    @Override public void onSaveRequest(SaveRequest r, SaveCallback c) { c.onSuccess(); }
}
