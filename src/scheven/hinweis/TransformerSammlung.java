/**
 *
 */
package scheven.hinweis;

import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import javax.naming.OperationNotSupportedException;

import de.dnb.basics.applicationComponents.MyFileUtils;
import de.dnb.basics.applicationComponents.strings.StringUtils;
import de.dnb.basics.applicationComponents.tuples.Pair;
import de.dnb.basics.collections.BiMultimap;
import de.dnb.basics.collections.CollectionUtils;
import de.dnb.basics.collections.Frequency;
import de.dnb.basics.collections.ListMultimap;
import de.dnb.basics.collections.ListUtils;
import de.dnb.basics.collections.Multimap;
import de.dnb.gnd.exceptions.IllFormattedLineException;
import de.dnb.gnd.parser.Field;
import de.dnb.gnd.parser.Format;
import de.dnb.gnd.parser.Record;
import de.dnb.gnd.parser.RecordReader;
import de.dnb.gnd.parser.Repeatability;
import de.dnb.gnd.parser.Subfield;
import de.dnb.gnd.parser.line.GNDPersonLine;
import de.dnb.gnd.parser.line.Line;
import de.dnb.gnd.parser.line.LineFactory;
import de.dnb.gnd.parser.line.LineParser;
import de.dnb.gnd.parser.tag.GNDTagDB;
import de.dnb.gnd.utils.GNDUtils;
import de.dnb.gnd.utils.Komprimierer;
import de.dnb.gnd.utils.PersonUtils;
import de.dnb.gnd.utils.RecordUtils;
import de.dnb.gnd.utils.SubfieldUtils;
import de.dnb.gnd.utils.formatter.Pica3Formatter;
import de.dnb.gnd.utils.formatter.RDAFormatter;

/**
 * Tb-Sätze findet man mit
 *
 * "f bbg t[ub]* und rcc saml".
 *
 * Diese in die Datei TbSaml.txt downloaden. Die Sammlungs-Sätze findet man mit
 *
 * "f rlh (sammlung or Bibliothek or Nachlass or Musikbibliothek)"
 *
 * Diese in die Datei TbTuSaml.txt downloaden
 *
 * * @author baumann
 *
 */
final class TransformerSammlung extends Transformer {

	static final List<String> BUZZWORDS = Arrays.asList("Sammlung", "Nachlass",
			"Bibliothek", "Musikbibliothek", "Archiv", "Museumsbau",
			"Firmenarchiv", "Handbibliothek");
	static final List<String> IDN_BUZZWORDS = Arrays.asList("041288440",
			"041238117", "040064395", "041288386", "040028593", "041249704",
			"041390245", "953314537");
	static final String FILE_NAME_OUT_PART = "Sammlungen";
	static String fileNameIDNsZuLoeschen = Util.FOLDER + "idns_zu_loeschen_"
			+ FILE_NAME_OUT_PART + ".txt";

	/**
	 * Soll an die 130 noch $gSammlung angehängt werden, nur weil es noch
	 * mögliche konkurrierende Tb-Sätze gibt?
	 */
	static final boolean KORR_1XX_WG_TB = true;

	private static BiMultimap<String, String> idSammler2TbTuNamePlusNID = BiMultimap
			.createSetMap();
	private static BiMultimap<String, String> nameTbTu2TbTuNamePlusNID = BiMultimap
			.createSetMap();
	private static Transformer transformer;
	private static ListMultimap<String, Record> name2records = new ListMultimap<>();
	private static Map<String, Set<Pair<String, String>>> name2combi = new HashMap<>();
	private static Frequency<String> name2count = new Frequency<>();
	private static PrintWriter outHTML;
	private static PrintWriter log;
	private static PrintWriter prod;
	private static PrintWriter zuloeschen;
	private static Map<String, Integer> name2combiSize = new HashMap<>();

	/**
	 * @param typ
	 */
	TransformerSammlung(final char typ) {
		super(typ, true);// true: isSammlung
		tbs = "d";
		try {
			line008 = LineParser.parseGND("008 win");
		} catch (final IllFormattedLineException e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}
	}

	/**
	 * Die Sachbegriffe (Sammlung, Nachlass) aus idnExpansionkombi werden mit
	 * der Personenangabe verkettet.
	 */
	@Override
	void make1XX(final Set<Pair<String, String>> idnExpansionkombi,
			final Record newRecord) {

		final Collection<Record> records = db.getRecords(idnExpansionkombi);
		final Set<String> moeglicheNamen = new LinkedHashSet<>();
		records.forEach(hinweisRecord ->
		{
			final List<String> dollarxe = RecordUtils.getContents(hinweisRecord,
					"1..", 'x', 'a'); // Wenn gar kein $x vorhanden ist, dann $a
										// als Notlösung
			// .getContentsOfAllSubfields(hinweisRecord, "100", 'x');
			if (dollarxe.isEmpty())
				return;
			String dollarX = ListUtils.getLast(dollarxe);
			// Shortcut-Patches:
			if ("Ästhetik".equals(dollarX)
					|| "Museumsbau Ingvild Goetz".equals(dollarX))
				dollarX = "Sammlung " + dollarX;
			if ("Ingram, John Henry".equals(dollarX))
				dollarX = "Sammlung John Henry Ingram";
			if ("Collection".equals(dollarX) && RecordUtils
					.getContentsOfAllSubfields(hinweisRecord, "260", '9')
					.contains("949899844"))
				dollarX = "Alaska Commercial Company Collection";
			moeglicheNamen.add(dollarX);
		});
		moeglicheNamen.removeAll(BUZZWORDS);
		// Wenn es keine moeglichen Namen gibt, dann die Alternative:
		if (moeglicheNamen.isEmpty()) {
			// oder: moeglicheNamen.size() != 1, dann kein concatenate
			make1XXAlternative(idnExpansionkombi, newRecord);
			return;
		}
		// Versuch.
		// String moeglicherName = StringUtils.concatenate(" // ",
		// moeglicheNamen);
		// Wenn es mehrere Namen gibt, dann ist das am "//" zu
		// erkennen.

		// Es wurde aber zunächste eine andere Lösung besprochen: Der längste
		// ist 130, alle anderen (so vorhanden) kommen in die 430:
		String moeglicherName = "";
		int lmax = 0;
		for (final String name : moeglicheNamen) {
			final int lakt = name.length();
			if (lakt > lmax) {
				moeglicherName = name;
				lmax = lakt;
			}
		}
		moeglicheNamen.remove(moeglicherName);

		// Jetzt die neue Ansetzung erzeugen:
		try {
			final Line line130 = LineParser.parseGND("130 " + moeglicherName);
			newRecord.add(line130);
			for (final String name : moeglicheNamen) {
				final Line line430 = LineParser.parseGND("430 " + name);
				newRecord.add(line430);
			}
		} catch (final IllFormattedLineException
				| OperationNotSupportedException e) {
		}
	}

	/**
	 * Die Sachbegriffe (Sammlung, Nachlass) aus idnExpansionkombi werden mit
	 * der Personenangabe verkettet.
	 */
	//
	void make1XXAlternative(final Set<Pair<String, String>> idnExpansionkombi,
			final Record newRecord) {
		final Multimap<Character, Pair<String, String>> signatureMap = Util
				.getSignatureMap(idnExpansionkombi);

		String feld1XX = "";

		// s:
		final List<String> anteilS = new ArrayList<>();
		final List<Pair<String, String>> idnPlusExpansionList = (List<Pair<String, String>>) signatureMap
				.getNullSafe('s');
		Collections.reverse(idnPlusExpansionList);
		boolean buzzWordFound = false;
		for (final Pair<String, String> idnPlusExpansion : idnPlusExpansionList) {
			try {
				final String nameS = Util.getName(idnPlusExpansion);
				if (buzzWordFound && BUZZWORDS.contains(nameS))
					continue;// damit nur ein Buzzword in den Namen eingeht
				final Line tempLine = LineParser.parseGND("150 " + nameS);
				anteilS.add(Util.ohneDollarGmitBlank(tempLine));
				if (BUZZWORDS.contains(nameS))
					buzzWordFound = true;
			} catch (final IllFormattedLineException e) {
				// nix
			}
		}
		final String concatenated = StringUtils.concatenate(" ", anteilS);
		// damit nur eines der Buzzwords in den Namen eingeht:

		feld1XX += concatenated;

		// + p, sofern vorhanden. Andernsfalls müssen die Sachbegriffe reichen:
		final Collection<Pair<String, String>> dollarPs = signatureMap
				.getNullSafe('p');
		if (!dollarPs.isEmpty())
			try {
				final Pair<String, String> first = ListUtils.getLast(dollarPs);
				// tempLine, weil man das besser umwandeln kann, wenn der String
				// geparst ist.
				final GNDPersonLine tempLine = (GNDPersonLine) LineParser
						.parseGND("100 " + Util.getName(first));
				final String name = PersonUtils.getName(tempLine, false);
				feld1XX += " " + name;
			} catch (final IllFormattedLineException e) {
				e.printStackTrace();
			}

		// Jetzt die neue Ansetzung erzeugen:
		try {
			final Line line130 = LineParser.parseGND("130 " + feld1XX);
			newRecord.add(line130);
		} catch (final IllFormattedLineException
				| OperationNotSupportedException e) {
		}
	}

	/**
	 * Anpassen.
	 */
	@Override
	protected void filter() {
		// Sammlung (IDN
		db.retainIfKombi(kombi ->
		{
			return kombi.stream().map(Pair::getFirst)
					.anyMatch(idn -> IDN_BUZZWORDS.contains(idn));// Sammlung
		});

		// Auch mehr als zweigliedrige verarbeiten, daher auskommentiert:
		// db.retainIfKombi(kombi ->
		// {
		// final Multiset<Character> sigset = new Multiset<>(
		// Util.getSignature(kombi));
		// return sigset.equals(ps);
		// });
	}

	/**
	 * $4 saml (Sammler)
	 */
	@Override
	public void veraerbeiteP(final Record newRecord, final String idn260,
			final String expans260)
			throws OperationNotSupportedException, IllFormattedLineException {
		newRecord.add(LineParser
				.parseGND("500 !" + idn260 + "!" + expans260 + "$4saml"));
	}

	/**
	 * @param args
	 * @throws IllFormattedLineException
	 * @throws OperationNotSupportedException
	 * @throws IOException
	 *             out
	 */
	public static void main(final String[] args)
			throws OperationNotSupportedException, IllFormattedLineException,
			IOException {

		leseTbTu();
		initialisiere();

		// Da für den Namen das letzte $x ausgewertet wird, kann es sein, dass
		// mehrere Datensätze den gleichen Namen haben. Diese Datensätze müssen
		// noch gemergt und verschönert werden. Danach wird ausgegeben:
		name2records.getKeySet().forEach(name ->
		{
			final List<Record> records = (List<Record>) name2records.get(name);
			final Record destRecord = records.get(0); // einer wird
														// ausgezeichnet
			for (int i = 1; i < records.size(); i++) {
				merge(destRecord, records.get(i));
			}

			final List<String> hinweisNids = verbessere(name, destRecord);

			final int size = hinweisNids.size();
			outHTML.println("Es gibt " + size
					+ (size == 1 ? " Hinweisdatensatz" : " Hinweisdatensätze")
					+ " zum nachfolgenden Datensatz:");
			outHTML.println(hinweisNids + "<br>");

			// Mögliche Tb/Tu erkennen:
			final Collection<String> samlIDs = getSammlerIDs(destRecord);
			final Set<String> concurrentByCollector_namePlusNID = CollectionUtils
					.intersection(samlIDs,
							idSammler2TbTuNamePlusNID.getKeySet());
			final Collection<String> concurrentByName_namePlusNID = nameTbTu2TbTuNamePlusNID
					.get(name);
			if (!concurrentByCollector_namePlusNID.isEmpty()
					|| !concurrentByName_namePlusNID.isEmpty()) {
				if (KORR_1XX_WG_TB
						// TODO: Eingrenzen nur auf Namensgleiche:
						&& !concurrentByName_namePlusNID.isEmpty()) {
					try {
						// 1XX korrigieren:
						Line line130 = RecordUtils.getFirstLineTagGivenAsString(
								destRecord, "130").first;
						RecordUtils.removeLines(destRecord, line130);
						final List<Subfield> subs = line130.getSubfields();
						final Subfield dollarG = new Subfield(GNDTagDB.DOLLAR_G,
								"Sammlung");
						subs.add(dollarG);
						final LineFactory factory = line130.getTag()
								.getLineFactory();
						factory.load(subs);
						line130 = factory.createLine();
						destRecord.add(line130);

					} catch (final IllFormattedLineException
							| OperationNotSupportedException e) {
						e.printStackTrace();
					}
				}

				outHTML.println(
						"<br>Es gibt mögliche konkurrierende Tb- oder Tu-Datensätze: <br>");
				final Set<String> konkurr = new HashSet<>();
				concurrentByCollector_namePlusNID.forEach(samlID ->
				{
					konkurr.addAll(
							idSammler2TbTuNamePlusNID.getValueSet(samlID));
				});
				konkurr.addAll(concurrentByName_namePlusNID);
				outHTML.println(konkurr + "<br>");
				// Die konkurrierenden jetzt noch in den Datensatz einbringen:
				konkurr.forEach(konk ->
				{
					try {
						if (konk.contains("Tb (NID")) {
							konk = konk.replace(" Tb (NID: ", " (NID: ");
							destRecord.add(LineParser.parseGND(
									"667 ggf. konkurrierender Körperschaftsdatensatz: "
											+ konk));
						} else {
							konk = konk.replace(" Tu (NID: ", " (NID: ");
							destRecord.add(LineParser.parseGND(
									"667 ggf. konkurrierender Werkdatensatz: "
											+ konk));
						}
					} catch (OperationNotSupportedException
							| IllFormattedLineException e) {
						// TODO Auto-generated catch block
						e.printStackTrace();
					}
				});
			}

			outHTML.println("<br>");
			outHTML.println(Pica3Formatter.toHTML(destRecord));
			outHTML.println("<br><br><br>");
			prod.println(RecordUtils.toPica(destRecord, Format.PICA3, false,
					null, '0'));
			prod.println();
			log.println(destRecord);
			log.println();
		});

		System.out.println("Anzahl der neu erzeugten Datensätze: "
				+ transformer.db.getAnzahlKombinationen());
		System.out.println("Anzahl der bearbeiteten Hinweissätze: "
				+ transformer.db.getAnzahlHinweissaetze());
		transformer.idnsHinweis.forEach(zuloeschen::println);

		final Collection<String> greater = name2count.getGreater(1);
		System.out.println("Anzahl der mehrfachen Namen: " + greater.size());
		System.out.println("Die mehrfachen Namen: " + greater);
		Komprimierer.toGZip(transformer.db.getAlleHinweisRecords(),
				Util.FOLDER + "Zu_loeschende_Hinweissaetze");
		final PrintWriter outHinweis = MyFileUtils.outputFile(
				Util.FOLDER + "Zu_loeschende_Hinweissaetze" + ".txt", false);
		transformer.db.getAlleHinweisRecords().forEach(record ->
		{
			if (transformer.idnsHinweis.contains(record.getId())) {
				outHinweis.println(RecordUtils.toPica(record));
				outHinweis.println("------------");
			}
		});
		MyFileUtils.safeClose(outHinweis);
		MyFileUtils.safeClose(outHTML);
		MyFileUtils.safeClose(log);
		MyFileUtils.safeClose(prod);
		MyFileUtils.safeClose(zuloeschen);

	}

	/**
	 *
	 * @param name
	 * @param record
	 * @return
	 */
	private static List<String> verbessere(final String name,
			final Record record) {
		// 667 ist durch das Mergen ein wenig durcheinander:
		final ArrayList<Line> lines667 = RecordUtils.getLines(record, "667");
		lines667.sort((l1, l2) -> l1.toString().compareTo(l2.toString()));
		RecordUtils.removeTags(record, "667");
		lines667.forEach(line ->
		{
			try {
				record.addWithoutDuplicates(line);
			} catch (final OperationNotSupportedException e) {
				e.printStackTrace();
			}
		});

		// 550 obin korrigieren, aber von "Sammlung" abweichende in 678
		// aufbewahren:
		try {
			final List<Line> lines550 = RecordUtils.getLinesWithSubfield(record,
					"550", '4', "obin");
			RecordUtils.removeLines(record, lines550);
			record.add(LineParser.parseGND(
					"550 !" + "041288440" + "!" + "Sammlung [Tsz]" + "$4obin"));
			final List<String> abweichendeOBIN = lines550.stream()
					.map(line -> SubfieldUtils.getContentOfFirstSubfield(line,
							'8'))
					.map(s -> s.replaceAll(" \\[Ts.\\]", ""))
					.filter(s -> !s.equals("Sammlung"))
					.filter(s -> BUZZWORDS.contains(s))
					.collect(Collectors.toList());
			if (!abweichendeOBIN.isEmpty()) {
				final String phrase = StringUtils.concatenate(" oder ",
						abweichendeOBIN);
				record.add(LineParser.parseGND(
						"678 $bursprünglich als " + phrase + " bezeichnet"));
			}
			for (final Line line : lines550) {
				final String idn = SubfieldUtils.getContentOfFirstSubfield(line,
						'9');
				if (!IDN_BUZZWORDS.contains(idn)) { // Dann hat es wohl
													// thematischen Bezug
													// oder so...
					final String exp = SubfieldUtils
							.getContentOfFirstSubfield(line, '8');
					record.add(LineParser
							.parseGND("550 !" + idn + "!" + exp + "$4rela"));
				}
			}
		} catch (OperationNotSupportedException | IllFormattedLineException e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}

		// 551 korrigieren mit $4rela anstatt $4orta
		final List<Line> lines551 = RecordUtils.getLines(record, "551");
		RecordUtils.removeLines(record, lines551);
		lines551.forEach(line551 ->
		{
			try {

				Line newLine = SubfieldUtils.replaceAll(line551, '4', "orta",
						"rela");
				newLine = SubfieldUtils.replaceAll(newLine, '4', "geow",
						"rela");
				newLine = SubfieldUtils.getNewLineRemovingSubfields(newLine,
						'X');
				record.add(newLine);
			} catch (final OperationNotSupportedException e) {
				// TODO Auto-generated catch block
				e.printStackTrace();
			}
		});

		// in 430 stehen die ursprünglichen IDNs am Ende, z.B.:
		// $valte Vorzugsbenennung aus dem Hinweisdatensatz 7509435-6
		final Field felder430 = RecordUtils.getFieldGivenAsString(record,
				"430");

		final List<String> hinweisNids = felder430.getLines().stream()
				.filter(line ->
				{
					final String dollarV = SubfieldUtils
							.getContentOfFirstSubfield(line, 'v');
					return dollarV != null;
				}).map(line ->
				{
					final String dollarV = SubfieldUtils
							.getContentOfFirstSubfield(line, 'v');
					return dollarV
							.substring(transformer.dollarV430.length() - 2);
				}).collect(Collectors.toList());

		final int kombiSize = name2combiSize.get(name);
		if (kombiSize != 2) {
			outHTML.println(
					"Die Zahl der in den Hinweisdatensätzen verlinkten Schlagwörter weicht vom Standard "
							+ "(s + p) ab. Es wurden " + kombiSize
							+ " Schlagwörter in der 260 verlinkt.");
			outHTML.println("<br>");
			// dann 500 korrigieren mit $4rela anstatt $4saml

			final List<Line> lines500 = RecordUtils.getLines(record, "500");
			if (lines500.size() > 1) {// Ist das sinnvoll?
				RecordUtils.removeLines(record, lines500);
				lines500.forEach(line500 ->
				{
					try {

						record.add(SubfieldUtils.replaceAll(line500, '4',
								"saml", "rela"));
					} catch (final OperationNotSupportedException e) {
						// TODO Auto-generated catch block
						e.printStackTrace();
					}
				});
			}
		}

		erzeuge680(record, hinweisNids, transformer.db);
		return hinweisNids;
	}

	/**
	 * Erzeugt die Ausgabefiles, initialisiert den Transformer und erzeugt aus
	 * jeder Kombination einen neuen Datensatz. Dieser wird mit Standardfeldern
	 * versehen und mit den Inhalten der zur Kombination gehörenden
	 * Hinweisdatensätze angereichert. Ein passender Name wird auch gebildet.
	 * <br>
	 * <br>
	 * Diese neuerzeugten Datensätze werden in den entsprechenden Maps name2...
	 * abgelegt. Dabei kann es natürlich sein, dass zu einem Namen mehrere
	 * Datensätze existieren. Diese müssen noch gemergt werden.
	 *
	 * @throws IOException
	 */
	private static void initialisiere() throws IOException {
		final String htmlPrefix = Transformer.DEBUG ? "test_" : "Produktion_";
		outHTML = MyFileUtils.outputFile(
				Util.FOLDER + htmlPrefix + FILE_NAME_OUT_PART + ".html", false);
		log = MyFileUtils.outputFile(
				Util.FOLDER + "log_" + FILE_NAME_OUT_PART + ".txt", false);
		prod = MyFileUtils.outputFile(
				Util.FOLDER + "produktion_" + FILE_NAME_OUT_PART + ".txt",
				false);
		transformer = new TransformerSammlung('u');
		zuloeschen = MyFileUtils.outputFile(fileNameIDNsZuLoeschen, false);

		// Erst mal Datensätze aus den Kombinationen erzeugen.
		// Diese werden noch eventuell gemergt und angereichert.
		transformer.db.getIdnExpansionKombis().forEach(kombi ->
		{
			try {
				final Record newRec = transformer.createRecord(kombi); // mit
																		// Namen
				final String name = GNDUtils.getNameOfRecord(newRec);
				name2count.add(name);
				name2records.add(name, newRec);
				name2combiSize.put(name, kombi.size());
				name2combi.put(name, kombi);
			} catch (OperationNotSupportedException
					| IllFormattedLineException e) {
				e.printStackTrace();
			}
		});
	}

	public static void leseTbTu() throws IOException {
		final RecordReader tbtuReader = RecordReader
				.getMatchingReader(Util.FOLDER + "TbTuSaml.txt");
		System.err.println("Lese Tb/Tu");
		tbtuReader.forEach(tbtuRecord ->
		{
			final String tbtuId = GNDUtils.getNID(tbtuRecord);
			final char type = GNDUtils.getRecordType(tbtuRecord);
			String name = "";
			try {
				name = RDAFormatter.getPureRDAHeading(tbtuRecord);
			} catch (final IllFormattedLineException e) {
				// TODO Auto-generated catch block
				e.printStackTrace();
			}
			final String tbtuNamePlusNID = name + " T" + type + " (NID: "
					+ tbtuId + ")";
			System.err.println(tbtuNamePlusNID);
			nameTbTu2TbTuNamePlusNID.add(name, tbtuNamePlusNID);
			final Collection<String> samlIds = getSammlerIDs(tbtuRecord);
			for (final String samlID : samlIds) {
				idSammler2TbTuNamePlusNID.add(samlID, tbtuNamePlusNID);
			}
		});
	}

	private static void erzeuge680(final Record destRecord,
			final List<String> hinweisNids, final HinweisDB db) {

		final Set<String> namenIn206 = new LinkedHashSet<>();
		final Set<String> buzzwords = new LinkedHashSet<>();

		final Set<String> namen = new LinkedHashSet<>();

		// Erst mal aufteilen, damit die Buzzwords hinten stehen:
		for (final String nid : hinweisNids) {
			final Set<Pair<String, String>> kombi = db.getKombi(nid);
			kombi.forEach(pair ->
			{
				String exp = pair.second;
				final String idn = pair.getFirst();
				if (exp == null) { // Zeit-SW
					namenIn206.add(idn);
					return;
				}
				exp = exp.replaceAll("\\$.", " ");
				if (IDN_BUZZWORDS.contains(idn))
					buzzwords.add(exp);
				else
					namenIn206.add(exp);
			});
		}

		namen.addAll(namenIn206);
		namen.addAll(buzzwords);

		final String auflistung = namen.stream()
				.collect(Collectors.joining(" ; "));

		try {
			destRecord.add(LineParser.parseGND(
					"680 Hinweis für die Sacherschließung: Seit 2021 werden Werk-Normsätze für Sammlungen"
							+ " (Entitätencode win) nicht mehr verwendet. Kombiniere Einzelschlagwörter für die"
							+ " Beschreibung der Sammlung. Hier konkret: "
							+ auflistung));
		} catch (OperationNotSupportedException | IllFormattedLineException e) {
			// TODO Auto-generated catch block
			e.printStackTrace();
		}

	}

	/**
	 *
	 * @param record
	 *            nicht null
	 * @return Alle Sammler im Datensatz (500 $asaml)
	 */
	private static Collection<String> getSammlerIDs(final Record record) {
		final ArrayList<Line> lines500 = RecordUtils.getLines(record, "500");
		final List<Line> samlLines = GNDUtils.getLinesWithDollar4(lines500,
				"saml");
		return SubfieldUtils.getContentsOfFirstSubfields(samlLines, '9');
	}

	/**
	 * Sammelt alle Informationen aus sourceRecord und ergänzt sie in
	 * destRecord.
	 *
	 */

	static void merge(final Record destRecord, final Record sourceRecord) {
		if (sourceRecord == null)
			return;

		// Ländercode + Syst.:
		final Set<String> ccs = new LinkedHashSet<>(
				GNDUtils.getCountryCodes(destRecord));
		ccs.addAll(GNDUtils.getCountryCodes(sourceRecord));
		if (!ccs.isEmpty()) {
			try {
				final Line line043 = LineParser
						.parseGND("043 " + StringUtils.concatenate(";", ccs));
				RecordUtils.removeTags(destRecord, "043");
				destRecord.add(line043);
			} catch (OperationNotSupportedException
					| IllFormattedLineException e) {
				// TODO Auto-generated catch block
				e.printStackTrace();
			}
		}

		final Set<String> systs = new LinkedHashSet<>(
				GNDUtils.getGNDClassifications(destRecord));
		systs.addAll(GNDUtils.getGNDClassifications(sourceRecord));
		if (!systs.isEmpty()) {
			try {
				final Line line065 = LineParser
						.parseGND("065 " + StringUtils.concatenate(";", systs));
				RecordUtils.removeTags(destRecord, "065");
				destRecord.add(line065);
			} catch (OperationNotSupportedException
					| IllFormattedLineException e) {
				// TODO Auto-generated catch block
				e.printStackTrace();
			}
		}

		// Alle wiederholbaren Felder werden übernommen:
		sourceRecord.getLines().forEach(line ->
		{
			try {
				if (line.getTag().repeatability == Repeatability.REPEATABLE)
					destRecord.addWithoutDuplicates(line);
			} catch (final OperationNotSupportedException e) {
				//
			}
		});
	}
}