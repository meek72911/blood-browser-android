package io.meek.bloodreader;

import android.content.Context;
import android.graphics.Rect;
import android.view.KeyEvent;
import android.view.autofill.AutofillValue;
import android.view.inputmethod.*;
import android.widget.AutoCompleteTextView;

/** Eligibility hint for the separate protected dialog, never an authorization.
 * Edits must start empty or replace the entire field through the current focused editor. */
final class ManualAddress extends AutoCompleteTextView {
    private boolean direct,editing;
    private InputConnection connection;
    ManualAddress(Context c){super(c);}
    void invalidateSource(){direct=false;connection=null;}
    boolean consumeDirect(){boolean result=direct;invalidateSource();return result;}
    @Override protected void onTextChanged(CharSequence text,int start,int before,int count){
        super.onTextChanged(text,start,before,count);
        direct=editing&&isFocused()&&text.length()>0&&(direct||(start==0&&count==text.length()));
    }
    @Override protected void replaceText(CharSequence suggestion){
        direct=false;
        try{super.replaceText(suggestion);}finally{direct=false;}
    }
    @Override public void autofill(AutofillValue value){
        direct=false;
        try{super.autofill(value);}finally{direct=false;}
    }
    @Override protected void onFocusChanged(boolean focused,int direction,Rect old){
        super.onFocusChanged(focused,direction,old);
        if(!focused)invalidateSource();
    }
    @Override public boolean onKeyDown(int code,KeyEvent event){
        boolean previous=editing;
        editing=isFocused()&&event.isPrintingKey()&&!event.isCtrlPressed()&&!event.isAltPressed()&&!event.isMetaPressed();
        try{return super.onKeyDown(code,event);}finally{editing=previous;}
    }
    @Override public InputConnection onCreateInputConnection(EditorInfo options){
        InputConnection input=super.onCreateInputConnection(options);
        if(input==null){invalidateSource();return null;}
        return connection=new InputConnectionWrapper(input,false){
            private boolean accept(CharSequence value,int cursor,boolean composing){
                boolean previous=editing;
                editing=this==connection&&isFocused();
                try{
                    return composing?super.setComposingText(value,cursor):super.commitText(value,cursor);
                }finally{editing=previous;}
            }
            @Override public boolean commitText(CharSequence text,int cursor){return accept(text,cursor,false);}
            @Override public boolean setComposingText(CharSequence text,int cursor){return accept(text,cursor,true);}
        };
    }
}
