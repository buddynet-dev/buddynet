import { useCallback, useMemo, useState } from "react";
import { selectLocalFile } from "../api/localFilesApi.js";

const NUMERIC_TYPES = new Set([
  "TINYINT", "SMALLINT", "INTEGER", "BIGINT", "HUGEINT",
  "UTINYINT", "USMALLINT", "UINTEGER", "UBIGINT",
  "FLOAT", "REAL", "DOUBLE",
]);

function isNumericType(type) {
  if (!type) return false;
  const upper = type.toUpperCase();
  return NUMERIC_TYPES.has(upper)
    || upper.startsWith("DECIMAL")
    || upper.startsWith("NUMERIC");
}

const STRING_TYPES = new Set(["VARCHAR", "TEXT", "CHAR", "BLOB"]);

export function isStringType(type) {
  if (!type) return false;
  const upper = type.toUpperCase();
  return STRING_TYPES.has(upper)
    || upper.startsWith("VARCHAR")
    || upper.startsWith("CHAR")
    || upper.startsWith("TEXT");
}

export function useLocalFileSelection() {
  const [selectedLocalFile, setSelectedLocalFile] = useState(null);
  const [selectingLocalFile, setSelectingLocalFile] = useState(false);
  const [localFileError, setLocalFileError] = useState(null);

  const columnOptions = useMemo(
    () => selectedLocalFile?.schema?.columns?.map(column => column.name) ?? [],
    [selectedLocalFile]
  );

  const numericColumnOptions = useMemo(
    () => selectedLocalFile?.schema?.columns
      ?.filter(column => isNumericType(column.type))
      .map(column => column.name) ?? [],
    [selectedLocalFile]
  );

  const stringColumnOptions = useMemo(
    () => selectedLocalFile?.schema?.columns
      ?.filter(column => isStringType(column.type))
      .map(column => column.name) ?? [],
    [selectedLocalFile]
  );

  const selectFile = useCallback(async () => {
    setSelectingLocalFile(true);
    setLocalFileError(null);

    try {
      const localFile = await selectLocalFile();
      setSelectedLocalFile(localFile);
      return localFile;
    } catch (err) {
      setLocalFileError(formatLocalFileError(err));
      return null;
    } finally {
      setSelectingLocalFile(false);
    }
  }, []);

  const clearSelectedFile = useCallback(() => {
    setSelectedLocalFile(null);
    setLocalFileError(null);
  }, []);

  const clearLocalFileError = useCallback(() => {
    setLocalFileError(null);
  }, []);

  return {
    selectedLocalFile,
    selectingLocalFile,
    localFileError,
    columnOptions,
    numericColumnOptions,
    stringColumnOptions,
    selectFile,
    clearSelectedFile,
    clearLocalFileError
  };
}

function formatLocalFileError(err) {
  if (err instanceof TypeError) {
    return "Network error. Please check your connection.";
  }

  return err.message;
}
