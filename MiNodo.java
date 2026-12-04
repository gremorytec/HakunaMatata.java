public class MiNodo extends SimpleNode {
    public String nombre;
    public String tipo;
    public String valor;

    public MiNodo(int id) {
        super(id);
    }

    public MiNodo(HakunaMatata p, int id) {
        super(p, id);
    }
}
