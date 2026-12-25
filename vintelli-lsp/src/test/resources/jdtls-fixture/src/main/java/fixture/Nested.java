package fixture;

public class Nested implements Runnable {

    @Override
    public void run() {
    }

    static class Inner extends Nested {

        int twice() {
            return 2;
        }

        @Override
        public void run() {
        }
    }
}
