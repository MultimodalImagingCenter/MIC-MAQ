package fr.curie.micmaq.helpers;

import ij.IJ;
import ij.ImageJ;
import ij.Prefs;
import ij.WindowManager;
import ij.gui.GenericDialog;
import ij.measure.ResultsTable;
import ij.plugin.PlugIn;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

public class SummarizeResults implements PlugIn {
    private static final String PREF_IMAGE_NAME = "summarize.imageName";
    @Override
    public void run(String arg) {

        // Fetch open table titles
        String[] openTables = WindowManager.getNonImageTitles(); // Gets all open non-image windows
        ArrayList<String> resultsTableTitles = new ArrayList<>();

        // Collect results table names
        for (String title : openTables) {
            if (ResultsTable.getResultsTable(title) != null) {
                resultsTableTitles.add(title);
            }
        }

        // If no tables are open, exit
        if (resultsTableTitles.isEmpty()) {
            IJ.error("No Results Tables are currently open!");
            return;
        }

        // Convert list of table titles to array
        String[] tableTitles = resultsTableTitles.toArray(new String[0]);


        String titleOri =  tableTitles[0];
        if(tableTitles.length>1){
            // Show a dialog to select the table and configure inputs
            GenericDialog gd = new GenericDialog("choose result window");
            gd.addChoice("Select Table", tableTitles, titleOri);
            gd.showDialog();
            if (gd.wasCanceled()) return;

            // Get the user's selected table
            titleOri = gd.getNextChoice();

        }

        ResultsTable rt = ResultsTable.getResultsTable(titleOri);
        // Get column headings
        String[] headings = rt.getHeadings();
        if (headings.length == 0) {
            IJ.error("No headings found in the Results Table.");
            return;
        }

        // Load preferences (or use defaults if not set)
        String defaultImageName = Prefs.get(PREF_IMAGE_NAME, headings[0]); // Default to 1rst column

        // Show the dialog to configure inputs
        GenericDialog gd = new GenericDialog("Summarize Results");
        gd.addChoice("Name of images", headings, defaultImageName);
        gd.showDialog();
        if (gd.wasCanceled()) return;

        // Extract user input from dialog
        String experimentNameColumnName = gd.getNextChoice();

        // Save preferences for future use
        Prefs.set(PREF_IMAGE_NAME, experimentNameColumnName);



        // Check if the "experiment name" column exists
        int experimentNameColumn = rt.getColumnIndex(experimentNameColumnName);
        if (experimentNameColumn == -1) {
            IJ.error("Column Not Found", "The 'experiment name' column was not found in the Results Table.");
            return;
        }

        ResultsTable summaryTable = new ResultsTable();
        summarize(summaryTable,rt,experimentNameColumn);
        summaryTable.show("Summary of "+titleOri);
    }

    private static String getSpotMethod(String heading) {
        int start = heading.indexOf("Spot(");
        if (start < 0) return null;
        int end = heading.indexOf(")", start + 5);
        if (end < 0) return null;
        return heading.substring(start + 5, end);
    }

    private static boolean isSpotCount(String heading) {
        return getSpotMethod(heading) != null && heading.endsWith("nr. spots");
    }

    private static boolean isSpotColumn(String heading) {
        return getSpotMethod(heading) != null;
    }

    private static String getSpotKey(String heading) {
        int start = heading.indexOf("Spot(");
        if (start < 0) return null;
        int end = heading.indexOf(")", start + 5);
        if (end < 0) return null;
        return heading.substring(0, end + 1);
    }

    private static boolean isSpotParameter(String heading) {
        if (!isSpotColumn(heading)) return false;
        return heading.endsWith(" model") || heading.endsWith(" probathr") || heading.endsWith(" prominence");
    }

    private static int getSpotCountColumn(ResultsTable rt, String heading) {
        String key = getSpotKey(heading);
        if (key == null) return -1;
        for (int i = 0; i <= rt.getLastColumn(); i++) {
            String candidate = rt.getColumnHeading(i);
            if (isSpotCount(candidate) && key.equals(getSpotKey(candidate))) return i;
        }
        return -1;
    }

    private static Map<String, SummaryData> aggregateTable(ResultsTable rt, int experimentNameColumn, ArrayList<String> names) {
        Map<String, SummaryData> summaryMap = new HashMap<>();
        if (rt == null || rt.getCounter() == 0) return summaryMap;
        int columnCount = rt.getLastColumn() + 1;
        for (int row = 0; row < rt.getCounter(); row++) {
            String experimentName = rt.getStringValue(experimentNameColumn, row);
            if (experimentName == null || experimentName.isEmpty() || experimentName.equals("0")) continue;
            SummaryData data = summaryMap.get(experimentName);
            if (data == null) {
                data = new SummaryData(columnCount);
                summaryMap.put(experimentName, data);
                if (!names.contains(experimentName)) names.add(experimentName);
            }
            for (int column = 0; column < columnCount; column++) {
                if (column == experimentNameColumn) continue;
                String heading = rt.getColumnHeading(column);
                if (heading == null) continue;
                if (heading.equals("Cell ID") || heading.equals("Nucleus ID")) {
                    data.sums[column]++;
                    continue;
                }
                if (isSpotParameter(heading)) {
                    String textValue = rt.getStringValue(column, row);
                    double numericValue = rt.getValue(column, row);
                    if (!Double.isNaN(numericValue)) {
                        data.numericParameters.putIfAbsent(heading, numericValue);
                    } else if (textValue != null && !textValue.isEmpty() && !textValue.equalsIgnoreCase("NaN")) {
                        data.textValues.putIfAbsent(heading, textValue);
                    }
                    continue;
                }
                double value = rt.getValue(column, row);
                if (!Double.isNaN(value)) data.sums[column] += value;
            }
            for (int column = 0; column < columnCount; column++) {
                String heading = rt.getColumnHeading(column);
                if (heading == null || !isSpotCount(heading)) continue;
                double spotCount = rt.getValue(column, row);
                if (!Double.isNaN(spotCount) && spotCount > 0) {
                    String spotKey = getSpotKey(heading);
                    data.positiveCounts.put(spotKey, data.positiveCounts.getOrDefault(spotKey, 0) + 1);
                }
            }
        }
        return summaryMap;
    }

    private static void writeSummary(ResultsTable summaryTable, ResultsTable rt, int experimentNameColumn, String experimentName, SummaryData data, boolean onlyPositiveSpot) {
        int idColumn = rt.getColumnIndex("Cell ID");
        String objectName = "Cell";
        if (idColumn < 0) {
            idColumn = rt.getColumnIndex("Nucleus ID");
            objectName = "Nuclei";
        }
        if (idColumn < 0) return;
        double objectCount = data.sums[idColumn];
        summaryTable.addValue(objectName+" nr.", objectCount);
        for (int column = 0; column <= rt.getLastColumn(); column++) {
            if (column == experimentNameColumn || column == idColumn) continue;
            String heading = rt.getColumnHeading(column);
            if (heading == null) continue;
            if (isSpotParameter(heading)) {
                if (data.textValues.containsKey(heading)) summaryTable.addValue(heading, data.textValues.get(heading));
                else if (data.numericParameters.containsKey(heading)) summaryTable.addValue(heading, data.numericParameters.get(heading));
                continue;
            }
            String spotKey = getSpotKey(heading);
            if (spotKey != null && onlyPositiveSpot) {
                int positiveCount = data.positiveCounts.getOrDefault(spotKey, 0);
                if (isSpotCount(heading)) {
                    double value = positiveCount > 0 ? data.sums[column] / positiveCount : 0;
                    summaryTable.addValue(heading, value);
                    summaryTable.addValue(spotKey+" positive "+objectName.toLowerCase()+" nr.", positiveCount);
                } else {
                    double value = positiveCount > 0 ? data.sums[column] / positiveCount : 0;
                    summaryTable.addValue(heading, value);
                }
            } else {
                double value = objectCount > 0 ? data.sums[column] / objectCount : 0;
                summaryTable.addValue(heading, value);
                if (onlyPositiveSpot && isSpotCount(heading)) summaryTable.addValue(spotKey+" positive "+objectName.toLowerCase()+" nr.", data.positiveCounts.getOrDefault(spotKey, 0));
            }
        }
    }

    public static void summarize(ResultsTable summaryTable, ResultsTable nucleiResultTable, int experimentNameColumn1, ResultsTable cellResultsTable, int experimentNameColumn2, boolean onlyPositiveSpot) {
        IJ.log("Unified summary - onlyPositiveSpot="+onlyPositiveSpot);
        ArrayList<String> names = new ArrayList<>();
        Map<String, SummaryData> nucleiSummary = aggregateTable(nucleiResultTable, experimentNameColumn1, names);
        Map<String, SummaryData> cellSummary = aggregateTable(cellResultsTable, experimentNameColumn2, names);
        for (String name : names) {
            SummaryData nucleiData = nucleiSummary.get(name);
            SummaryData cellData = cellSummary.get(name);
            if (nucleiData == null && cellData == null) continue;
            summaryTable.incrementCounter();
            if (nucleiResultTable != null && nucleiData != null) summaryTable.addValue(nucleiResultTable.getColumnHeading(experimentNameColumn1), name);
            else if (cellResultsTable != null && cellData != null) summaryTable.addValue(cellResultsTable.getColumnHeading(experimentNameColumn2), name);
            if (nucleiResultTable != null && nucleiData != null) writeSummary(summaryTable, nucleiResultTable, experimentNameColumn1, name, nucleiData, onlyPositiveSpot);
            if (cellResultsTable != null && cellData != null) writeSummary(summaryTable, cellResultsTable, experimentNameColumn2, name, cellData, onlyPositiveSpot);
        }
    }

    public static void summarize(ResultsTable summaryTable, ResultsTable rt, int experimentNameColumn){
        IJ.log("SUMMARIZE VERSION 1");
        // Create a map to store the summary
        Map<String, double[]> summaryMap = new HashMap<>();
        Map<String, double[]> summaryPoints = new HashMap<>();
        int columnCount = rt.getLastColumn() + 1;
        ArrayList<String> names=new ArrayList<>();

        // Iterate over the rows in the ResultsTable
        if(rt.getCounter()==0) return;
        for (int i = 0; i < rt.getCounter(); i++) {
            String experimentName = rt.getStringValue(experimentNameColumn, i);
            double[] values = new double[columnCount];

            // Retrieve values for each column in the row
            for (int j = 0; j < columnCount; j++) {
                if(rt.getColumnHeading(j).equals("Cell ID")||rt.getColumnHeading(j).equals("Nucleus ID")){
                    values[j]=1;
                }else {
                    double val = rt.getValue(j, i);
                    values[j] = Double.isNaN(val) ? 0 : val;
                }

            }

            // Summarize the values
            if (summaryMap.containsKey(experimentName)) {
                double[] existingValues = summaryMap.get(experimentName);
                for (int j = 0; j < values.length; j++) {
                    existingValues[j] += values[j];
                }
            } else {
                summaryMap.put(experimentName, values.clone());
                if(!experimentName.equals("0")) names.add(experimentName);
            }
        }

        // Display the summary
        summaryMap.remove("0");
        //for (Map.Entry<String, double[]> entry : summaryMap.entrySet()) {
        for(String name : names){
            double[] entry=summaryMap.get(name);
            summaryTable.incrementCounter();
            summaryTable.addValue(rt.getColumnHeading(experimentNameColumn), name);
            for (int i = 0; i < entry.length; i++) {
                int index=rt.getColumnIndex("Cell ID");
                if(index<0) index= rt.getColumnIndex("Nucleus ID");
                double nbCells=entry[index];
                if(i!=experimentNameColumn) {
                    if(rt.getColumnHeading(i).equals("Cell ID")){
                        summaryTable.addValue("Cell nr.", nbCells);
                    }else if(rt.getColumnHeading(i).equals("Nucleus ID")) {
                        summaryTable.addValue("Nuclei nr.", nbCells);
                    }else{
                        summaryTable.addValue(rt.getColumnHeading(i), entry[i]/nbCells);
                    }
                }
            }
        }
    }



    /*public static void summarize(ResultsTable summaryTable, ResultsTable nucleiResultTable, int experimentNameColumn1, ResultsTable cellResultsTable, int experimentNameColumn2,boolean onlyPositiveSpot) {
            // Create a map to store the summary
            IJ.log("summary only positives spot:"+onlyPositiveSpot);
            IJ.log("SUMMARIZE VERSION 2 - onlyPositiveSpot="+onlyPositiveSpot);
            Map<String, double[]> summaryMap1 = new HashMap<>();
            Map<String, double[]> summaryMap2 = new HashMap<>();
            int columnCount1 = nucleiResultTable.getLastColumn() + 1;
            int columnCount2 = cellResultsTable.getLastColumn() + 1;
            boolean maxima=false;
            boolean thresh=false;
            ArrayList<String> names=new ArrayList<>();

            // Iterate over the rows in the first ResultsTable
            System.out.println("nucleiResultTable.getCounter():"+nucleiResultTable.getCounter());
            System.out.println("cellResultsTable.getCounter():"+cellResultsTable.getCounter());
            if(nucleiResultTable.getCounter()>0) {
                for (int i = 0; i < nucleiResultTable.getCounter(); i++) {
                    String experimentName = nucleiResultTable.getStringValue(experimentNameColumn1, i);
                    double[] values = new double[columnCount1 + 2];

                    // Retrieve values for each column in the row
                    for (int j = 0; j < columnCount1; j++) {
                        if (nucleiResultTable.getColumnHeading(j).equals("Nucleus ID")) {
                            values[j] = 1;
                        } else if (nucleiResultTable.getColumnHeading(j).endsWith("maxima nr. spots")) {
                            double val = nucleiResultTable.getValue(j, i);
                            if (val > 0) values[columnCount1]++;
                            values[j] = Double.isNaN(val) ? 0 :val;
                            maxima = true;
                        } else if (nucleiResultTable.getColumnHeading(j).endsWith("threshold nr. spots")) {
                            double val = nucleiResultTable.getValue(j, i);
                            if (val > 0) values[columnCount1 + 1]++;
                            values[j] = Double.isNaN(val) ? 0 :val;
                            thresh = true;
                        } else {
                            double val = nucleiResultTable.getValue(j, i);
                            if (Double.isNaN(val)) {
                                values[j] = 0;
                            } else {
                                values[j] = val;
                            }
                        }

                    }

                    // Summarize the values
                    if (summaryMap1.containsKey(experimentName)) {
                        double[] existingValues = summaryMap1.get(experimentName);
                        for (int j = 0; j < values.length; j++) {
                            if(!Double.isNaN(values[j])) existingValues[j] += values[j];
                        }
                    } else {
                        summaryMap1.put(experimentName, values.clone());
                        if (!experimentName.equals("0")) names.add(experimentName);
                    }
                }
            }//end if (nucleiResultTable.getCounter()>0)
            else{
                IJ.log("no nuclei results");
            }
            // Iterate over the rows in the second ResultsTable
            if(cellResultsTable.getCounter()>0) {
                for (int i = 0; i < cellResultsTable.getCounter(); i++) {
                    String experimentName = cellResultsTable.getStringValue(experimentNameColumn2, i);
                    double[] values = new double[columnCount2 + 2];

                    // Retrieve values for each column in the row
                    for (int j = 0; j < columnCount2; j++) {
                        if (cellResultsTable.getColumnHeading(j).equals("Cell ID")) {
                            values[j] = 1;
                        } else if (cellResultsTable.getColumnHeading(j).startsWith("Cell") && cellResultsTable.getColumnHeading(j).endsWith("maxima nr. spots")) {
                            double val = cellResultsTable.getValue(j, i);
                            if (val > 0) values[columnCount2]++;
                            values[j] = Double.isNaN(val) ? 0 :val;
                        } else if (cellResultsTable.getColumnHeading(j).startsWith("Cell") && cellResultsTable.getColumnHeading(j).endsWith("threshold nr. spots")) {
                            double val = cellResultsTable.getValue(j, i);
                            if (val > 0) values[columnCount2 + 1]++;
                            values[j] = Double.isNaN(val) ? 0 :val;
                        } else {
                            double val = cellResultsTable.getValue(j, i);
                            if (Double.isNaN(val)) {
                                values[j] = 0;
                            } else {
                                values[j] = val;
                            }
                        }
                    }

                    // Summarize the values
                    if (summaryMap2.containsKey(experimentName)) {
                        double[] existingValues = summaryMap2.get(experimentName);
                        for (int j = 0; j < values.length; j++) {
                            existingValues[j] += values[j];
                        }
                    } else {
                        summaryMap2.put(experimentName, values.clone());
                    }
                }
            }//end if (cellResultsTable.getCounter()>0)
            else{
                IJ.log("no cell results");
            }
            // Display the summary
            summaryMap1.remove("0");
            summaryMap2.remove("0");
            //for (Map.Entry<String, double[]> entry : summaryMap1.entrySet()) {
            for(String name : names){
                double[] entry=summaryMap1.get(name);
                if(entry!=null) {
                    summaryTable.incrementCounter();
                    summaryTable.addValue(nucleiResultTable.getColumnHeading(experimentNameColumn1), name);
                    System.out.println(name);
                    System.out.println("positive Nuclei count maxima: " + entry[columnCount1]);
                    System.out.println("positive Nuclei count threshold: " + entry[columnCount1 + 1]);
                    for (int i = 0; i < entry.length - 2; i++) {
                        int index = nucleiResultTable.getColumnIndex("Nucleus ID");
                        if (index < 0) index = nucleiResultTable.getColumnIndex("Cell ID");
                        double nbCells = entry[index];
                        if (i != experimentNameColumn1) {
                            if (nucleiResultTable.getColumnHeading(i).equals("Nucleus ID")) {
                                summaryTable.addValue("Nuclei nr.", nbCells);
                                if (onlyPositiveSpot && maxima)
                                    summaryTable.addValue("Nuclei positive maxima spots nr.", entry[columnCount1]);
                                if (onlyPositiveSpot && thresh)
                                    summaryTable.addValue("Nuclei positive threshold spots nr.", entry[columnCount1 + 1]);
                            } else {
                                if (nucleiResultTable.getColumnHeading(i).contains("Cell ID")) {

                                } else {
                                    double nbCellstmp = nbCells;

                                    summaryTable.addValue(nucleiResultTable.getColumnHeading(i), entry[i] / nbCellstmp);
                                    if (nucleiResultTable.getColumnHeading(i).contains("threshold") && entry[columnCount1 + 1] > 0) {
                                        nbCellstmp = entry[columnCount1 + 1];
                                        summaryTable.addValue(nucleiResultTable.getColumnHeading(i) + "(only positive)", entry[i] / nbCellstmp);
                                    } else if (nucleiResultTable.getColumnHeading(i).contains("max") && !nucleiResultTable.getColumnHeading(i).contains("prominence") && entry[columnCount1] > 0) {
                                        nbCellstmp = entry[columnCount1];
                                        summaryTable.addValue(nucleiResultTable.getColumnHeading(i) + "(only positive)", entry[i] / nbCellstmp);
                                    }
                                }
                            }
                        }
                    }
                }


                double[] entry2=summaryMap2.get(name);
                if(entry2!=null) {
                    if(entry==null){
                        summaryTable.incrementCounter();
                        summaryTable.addValue(cellResultsTable.getColumnHeading(experimentNameColumn1), name);
                    }
                    System.out.println(name);
                    System.out.println("positive Cell count maxima: " + entry2[columnCount2]);
                    System.out.println("positive Cell count threshold: " + entry2[columnCount2 + 1]);
                    for (int i = 0; i < entry2.length - 2; i++) {
                        int index = cellResultsTable.getColumnIndex("Cell ID");
                        if (index < 0) index = cellResultsTable.getColumnIndex("Nucleus ID");
                        double nbCells = entry2[index];
                        if (i != experimentNameColumn2) {
                            if (cellResultsTable.getColumnHeading(i).equals("Cell ID")) {
                                summaryTable.addValue("Cell nr.", nbCells);
                                if (onlyPositiveSpot && maxima)
                                    summaryTable.addValue("Cell positive maxima spots nr.", entry2[columnCount2]);
                                if (onlyPositiveSpot && thresh)
                                    summaryTable.addValue("Cell positive threshold spots nr.", entry2[columnCount2 + 1]);
                            } else {
                                if (cellResultsTable.getColumnHeading(i).contains("Nuclei ID")) {

                                } else {
                                    double nbCellstmp = nbCells;
                                    summaryTable.addValue(cellResultsTable.getColumnHeading(i), entry2[i] / nbCellstmp);
                                    if (cellResultsTable.getColumnHeading(i).contains("threshold") && entry2[columnCount2 + 1] > 0) {
                                        nbCellstmp = entry2[columnCount2 + 1];
                                        summaryTable.addValue(cellResultsTable.getColumnHeading(i) + "(only positive)", entry2[i] / nbCellstmp);
                                    } else if (cellResultsTable.getColumnHeading(i).contains("max") && !cellResultsTable.getColumnHeading(i).contains("prominence") && entry2[columnCount2] > 0) {
                                        nbCellstmp = entry2[columnCount2];
                                        summaryTable.addValue(cellResultsTable.getColumnHeading(i) + "(only positive)", entry2[i] / nbCellstmp);
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
*/
    private static class SummaryData {
        double[] sums;
        Map<String, Integer> positiveCounts = new HashMap<>();
        Map<String, String> textValues = new HashMap<>();
        Map<String, Double> numericParameters = new HashMap<>();
        SummaryData(int columnCount) {
            sums = new double[columnCount];
        }
    }
}
