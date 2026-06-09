import { useCallback, useMemo, useState } from "react";
import { selectLocalFile } from "../api/localFilesApi.js";

export function useLocalFileSelection() {
  const [selectedLocalFile, setSelectedLocalFile] = useState(null);
  const [selectingLocalFile, setSelectingLocalFile] = useState(false);
  const [localFileError, setLocalFileError] = useState(null);

  const columnOptions = useMemo(
    () => selectedLocalFile?.schema?.columns?.map(column => column.name) ?? [],
    [selectedLocalFile]
  );

  const selectFile = useCallback(async (chunkSizeBytes) => {
    setSelectingLocalFile(true);
    setLocalFileError(null);

    try {
      const localFile = await selectLocalFile(chunkSizeBytes);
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
