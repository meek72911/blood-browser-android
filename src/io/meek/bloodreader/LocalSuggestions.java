package io.meek.bloodreader;
import android.content.Context;
import android.widget.ArrayAdapter;
import android.widget.Filter;
import java.util.ArrayList;
import java.util.Locale;

/** Immutable local candidate snapshot. The filter thread never inspects browser state. */
final class LocalSuggestions extends ArrayAdapter<String> {
    private final ArrayList<String> candidates;
    LocalSuggestions(Context context,ArrayList<String> urls){
        super(context,android.R.layout.simple_dropdown_item_1line,new ArrayList<String>(urls));
        candidates=urls;
        setNotifyOnChange(false);
    }
    private final Filter filter=new Filter(){
        @Override protected FilterResults performFiltering(CharSequence constraint){
            String query=constraint==null?"":constraint.toString().toLowerCase(Locale.ROOT);
            String[] hits=new String[6];int count=0;
            if(query.length()>=2)for(String url:candidates){
                String key=url.toLowerCase(Locale.ROOT);
                if(key.startsWith(query)||key.startsWith(query,key.indexOf("://")+3)){
                    hits[count++]=url;if(count==hits.length)break;
                }
            }
            FilterResults result=new FilterResults();result.values=hits;result.count=count;return result;
        }
        @Override protected void publishResults(CharSequence constraint,FilterResults result){
            clear();
            if(result!=null&&result.values instanceof String[]){
                String[] hits=(String[])result.values;
                for(int i=0;i<result.count;i++)add(hits[i]);
            }
            notifyDataSetChanged();setNotifyOnChange(false);
        }
    };
    @Override public Filter getFilter(){return filter;}
}
