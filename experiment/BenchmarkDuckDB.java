import java.sql.*;

public class BenchmarkDuckDB {
    
    public static void main(String[] args) {
        String csvPath = "../TrayApplication/big_test.csv";
        if (args.length > 0) {
            csvPath = args[0];
        }
        
        System.out.println("=== DuckDB Java Benchmark ===");
        
        try {
            Class.forName("org.duckdb.DuckDBDriver");
            
            long totalStart = System.currentTimeMillis();
            
            // Load
            long start = System.currentTimeMillis();
            Connection conn = DriverManager.getConnection("jdbc:duckdb:");
            Statement stmt = conn.createStatement();
            stmt.execute("CREATE TABLE data AS SELECT * FROM read_csv_auto('" + csvPath + "')");
            long loadTime = System.currentTimeMillis() - start;
            System.out.printf("Load time: %.2fs%n", loadTime / 1000.0);
            
            // Count
            start = System.currentTimeMillis();
            ResultSet rs = stmt.executeQuery("SELECT COUNT(*) FROM data");
            rs.next();
            long count = rs.getLong(1);
            long countTime = System.currentTimeMillis() - start;
            System.out.printf("Count: %d (Time: %.4fs)%n", count, countTime / 1000.0);
            rs.close();
            
            // Find first numeric column
            String numericCol = null;
            ResultSet columns = stmt.executeQuery("DESCRIBE data");
            while (columns.next()) {
                String colName = columns.getString(1);
                String colType = columns.getString(2);
                if (colType.matches(".*(BIGINT|INTEGER|DOUBLE|DECIMAL|FLOAT).*")) {
                    numericCol = colName;
                    break;
                }
            }
            columns.close();
            
            long sumTime = 0;
            long avgTime = 0;
            
            if (numericCol != null) {
                // Sum
                start = System.currentTimeMillis();
                rs = stmt.executeQuery("SELECT SUM(\"" + numericCol + "\") FROM data");
                rs.next();
                double sum = rs.getDouble(1);
                sumTime = System.currentTimeMillis() - start;
                System.out.printf("Sum of '%s': %.2f (Time: %.4fs)%n", numericCol, sum, sumTime / 1000.0);
                rs.close();
                
                // Average
                start = System.currentTimeMillis();
                rs = stmt.executeQuery("SELECT AVG(\"" + numericCol + "\") FROM data");
                rs.next();
                double avg = rs.getDouble(1);
                avgTime = System.currentTimeMillis() - start;
                System.out.printf("Average of '%s': %.2f (Time: %.4fs)%n", numericCol, avg, avgTime / 1000.0);
                rs.close();
            }
            
            // Drop table to avoid slow cleanup
            start = System.currentTimeMillis();
            stmt.execute("DROP TABLE data");
            long dropTime = System.currentTimeMillis() - start;
            System.out.printf("Drop time: %.4fs%n", dropTime / 1000.0);
            
            // Cleanup
            start = System.currentTimeMillis();
            stmt.close();
            conn.close();
            long cleanupTime = System.currentTimeMillis() - start;
            System.out.printf("Cleanup time: %.4fs%n", cleanupTime / 1000.0);
            
            long totalTime = System.currentTimeMillis() - totalStart;
            System.out.printf("Total time: %.2fs%n", totalTime / 1000.0);
            
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
}
