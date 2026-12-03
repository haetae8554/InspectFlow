package kr.ac.kw.inspectflow;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

final class ItemList extends RecyclerView.Adapter<ItemList.Holder> {
    record Action(String label, Runnable run) {}
    record Row(String title, String description, Action secondary, Action primary, Runnable more) {}
    private final List<Row> rows = new ArrayList<>();

    ItemList(RecyclerView list) {
        list.setLayoutManager(new LinearLayoutManager(list.getContext()));
        list.setAdapter(this);
    }

    void show(List<Row> items) {
        rows.clear();
        rows.addAll(items);
        notifyDataSetChanged();
    }

    @Override public Holder onCreateViewHolder(ViewGroup parent, int viewType) {
        return new Holder(LayoutInflater.from(parent.getContext()).inflate(R.layout.list_row, parent, false));
    }

    @Override public void onBindViewHolder(Holder holder, int position) {
        Row row = rows.get(position);
        holder.title.setText(row.title());
        holder.description.setText(row.description());
        bind(holder.secondary, row.secondary());
        bind(holder.primary, row.primary());
        holder.more.setVisibility(row.more() == null ? View.GONE : View.VISIBLE);
        holder.more.setOnClickListener(row.more() == null ? null : view -> row.more().run());
    }

    private void bind(Button button, Action action) {
        button.setVisibility(action == null ? View.GONE : View.VISIBLE);
        button.setText(action == null ? "" : action.label());
        button.setOnClickListener(action == null ? null : view -> action.run().run());
    }

    @Override public int getItemCount() { return rows.size(); }

    static final class Holder extends RecyclerView.ViewHolder {
        final TextView title;
        final TextView description;
        final Button secondary;
        final Button primary;
        final Button more;

        Holder(View view) {
            super(view);
            title = view.findViewById(R.id.row_title);
            description = view.findViewById(R.id.row_description);
            secondary = view.findViewById(R.id.row_secondary);
            primary = view.findViewById(R.id.row_primary);
            more = view.findViewById(R.id.row_more);
        }
    }
}
